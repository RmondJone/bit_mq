'use client';

import React, { createContext, useContext, useEffect, useState } from 'react';
import { usePathname, useRouter } from 'next/navigation';
import { ShieldCheck } from 'lucide-react';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import {
  AUTH_EXPIRED_EVENT,
  AUTH_STORAGE_KEY,
  AUTH_UPDATED_EVENT,
  clearAuthSession,
  ensureValidAccessToken,
  getAuthSession,
  isAccessTokenExpiringSoon,
  saveAuthSessionFromToken,
  updateAuthSessionMeta,
} from '@/lib/auth/tokenStorage';
import type { AuthTokenResponse } from '@/lib/modules/auth/models/response/authToken.response';

export interface AuthContextValue {
  initialized: boolean;
  isAuthenticated: boolean;
  isChecking: boolean;
  username: string | null;
  totpEnabled: boolean;
  completeAuthSession: (tokenResp: AuthTokenResponse) => void;
  refreshAuthState: () => Promise<void>;
  syncProfileMeta: (meta: { username?: string; totpEnabled?: boolean }) => void;
  logout: (logoutAll?: boolean) => Promise<void>;
}

const AuthContext = createContext<AuthContextValue | null>(null);

// 注释：全局认证守卫与 Token 滑动自动续签上下文
// 时间：2026/11/26
// 作者：BitQuant
export function AuthProvider({ children }: { children: React.ReactNode }) {
  const pathname = usePathname();
  const router = useRouter();

  const [initialized, setInitialized] = useState<boolean>(true);
  const [isAuthenticated, setIsAuthenticated] = useState<boolean>(false);
  const [isChecking, setIsChecking] = useState<boolean>(true);
  const [username, setUsername] = useState<string | null>(null);
  const [totpEnabled, setTotpEnabled] = useState<boolean>(false);

  // 注释：检查系统初始化状态与当前浏览器缓存 Token 有效性（支持过期静默续签）
  async function refreshAuthState() {
    try {
      const localSession = getAuthSession();
      if (localSession) {
        await ensureValidAccessToken(false);
      }

      const res = await NetWorkController.getAuthStatus();
      const status = res?.data;
      if (!status) {
        setIsChecking(false);
        return;
      }

      setInitialized(Boolean(status.initialized));

      if (!status.initialized) {
        clearAuthSession(false);
        setIsAuthenticated(false);
        setUsername(null);
        setTotpEnabled(false);
        return;
      }

      if (status.authenticated) {
        setIsAuthenticated(true);
        setUsername(status.username || getAuthSession()?.username || 'admin');
        setTotpEnabled(Boolean(status.totpEnabled));
        updateAuthSessionMeta({
          username: status.username || undefined,
          totpEnabled: Boolean(status.totpEnabled),
        });
      } else {
        clearAuthSession(false);
        setIsAuthenticated(false);
        setUsername(null);
        setTotpEnabled(false);
      }
    } catch (err) {
      console.warn('鉴权状态校验异常:', err);
    } finally {
      setIsChecking(false);
    }
  }

  // 注释：登录或初始化成功后写入双 Token 并同步全局上下文
  function completeAuthSession(tokenResp: AuthTokenResponse) {
    const saved = saveAuthSessionFromToken(tokenResp);
    setInitialized(true);
    setIsAuthenticated(true);
    setIsChecking(false);
    setUsername(saved.username);
    setTotpEnabled(saved.totpEnabled);
  }

  // 注释：同步账户元信息（如改名或开启/关闭 2FA 后）
  function syncProfileMeta(meta: { username?: string; totpEnabled?: boolean }) {
    if (meta.username !== undefined) {
      setUsername(meta.username);
    }
    if (meta.totpEnabled !== undefined) {
      setTotpEnabled(meta.totpEnabled);
    }
    updateAuthSessionMeta(meta);
  }

  // 注释：安全退出登录并吊销服务端会话
  async function handleLogout(logoutAll = false) {
    const session = getAuthSession();
    try {
      await NetWorkController.logout({
        refreshToken: session?.refreshToken,
        logoutAll,
      });
    } catch {
      // 忽略网络或已过期异常，确保本地会话必然清除
    } finally {
      clearAuthSession(false);
      setIsAuthenticated(false);
      setUsername(null);
      setTotpEnabled(false);
      router.replace('/login');
    }
  }

  useEffect(function initAuthMount() {
    refreshAuthState();
  }, []);

  // 注释：根据初始化状态与登录态执行路由守卫跳转
  useEffect(
    function guardRouteNavigation() {
      if (isChecking) {
        return;
      }
      if (!initialized) {
        if (pathname !== '/setup') {
          router.replace('/setup');
        }
        return;
      }
      if (!isAuthenticated) {
        if (pathname !== '/login') {
          router.replace('/login');
        }
        return;
      }
      if (pathname === '/login' || pathname === '/setup') {
        router.replace('/');
      }
    },
    [isChecking, initialized, isAuthenticated, pathname, router]
  );

  // 注释：后台定时自动续签、窗口聚焦检查与跨标签页会话同步
  useEffect(
    function subscribeSessionLifecycle() {
      function handleAuthExpired() {
        setIsAuthenticated(false);
        setUsername(null);
        setTotpEnabled(false);
      }

      function handleAuthUpdated() {
        const latest = getAuthSession();
        if (latest) {
          setIsAuthenticated(true);
          setUsername(latest.username);
          setTotpEnabled(latest.totpEnabled);
        }
      }

      async function handlePeriodicRenew() {
        if (!isAuthenticated) {
          return;
        }
        if (isAccessTokenExpiringSoon()) {
          await ensureValidAccessToken(false);
        }
      }

      function handleVisibilityChange() {
        if (document.visibilityState === 'visible') {
          handlePeriodicRenew();
        }
      }

      function handleStorageSync(event: StorageEvent) {
        if (event.key !== AUTH_STORAGE_KEY) {
          return;
        }
        if (!event.newValue) {
          handleAuthExpired();
        } else {
          handleAuthUpdated();
        }
      }

      const timer = window.setInterval(handlePeriodicRenew, 5 * 60 * 1000);
      window.addEventListener(AUTH_EXPIRED_EVENT, handleAuthExpired);
      window.addEventListener(AUTH_UPDATED_EVENT, handleAuthUpdated);
      window.addEventListener('storage', handleStorageSync);
      document.addEventListener('visibilitychange', handleVisibilityChange);

      return function cleanupLifecycle() {
        window.clearInterval(timer);
        window.removeEventListener(AUTH_EXPIRED_EVENT, handleAuthExpired);
        window.removeEventListener(AUTH_UPDATED_EVENT, handleAuthUpdated);
        window.removeEventListener('storage', handleStorageSync);
        document.removeEventListener('visibilitychange', handleVisibilityChange);
      };
    },
    [isAuthenticated]
  );

  function shouldBlockProtectedRender(): boolean {
    if (isChecking) {
      return true;
    }
    if (!initialized && pathname !== '/setup') {
      return true;
    }
    if (initialized && !isAuthenticated && pathname !== '/login') {
      return true;
    }
    if (initialized && isAuthenticated && (pathname === '/login' || pathname === '/setup')) {
      return true;
    }
    return false;
  }

  function renderAuthCheckingOverlay() {
    return (
      <div className="min-h-screen bg-[#0b0e11] text-[#eaecef] flex flex-col items-center justify-center p-6">
        <div className="flex items-center gap-3 px-5 py-3.5 rounded-xl bg-[#181a20] border border-[#2b3139] shadow-xl">
          <ShieldCheck className="w-5 h-5 text-yellow-400 animate-pulse" />
          <span className="text-sm font-medium text-gray-200">正在校验终端安全会话...</span>
        </div>
      </div>
    );
  }

  const contextValue: AuthContextValue = {
    initialized,
    isAuthenticated,
    isChecking,
    username,
    totpEnabled,
    completeAuthSession,
    refreshAuthState,
    syncProfileMeta,
    logout: handleLogout,
  };

  return (
    <AuthContext.Provider value={contextValue}>
      {shouldBlockProtectedRender() ? renderAuthCheckingOverlay() : children}
    </AuthContext.Provider>
  );
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth 必须在 AuthProvider 内部使用');
  }
  return ctx;
}
