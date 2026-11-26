import axios from 'axios';
import type { ApiResponse } from '@/lib/axios/types';
import type { AuthTokenResponse } from '@/lib/modules/auth/models/response/authToken.response';

export interface AuthSession {
  accessToken: string;
  refreshToken: string;
  accessExpiresAt: number;
  refreshExpiresAt: number;
  username: string;
  totpEnabled: boolean;
}

export const AUTH_STORAGE_KEY = 'bitmq_auth_session';
export const AUTH_EXPIRED_EVENT = 'bitmq:auth-expired';
export const AUTH_UPDATED_EVENT = 'bitmq:auth-updated';
export const ACCESS_REFRESH_BUFFER_MS = 15 * 60 * 1000;

let refreshInFlightPromise: Promise<string | null> | null = null;

const bareRefreshClient = axios.create({
  baseURL: process.env.NEXT_PUBLIC_API_URL || '',
  timeout: 10000,
  headers: {
    'Content-Type': 'application/json',
  },
});

function isBrowser(): boolean {
  return typeof window !== 'undefined' && typeof window.localStorage !== 'undefined';
}

export function getAuthSession(): AuthSession | null {
  if (!isBrowser()) {
    return null;
  }
  try {
    const raw = window.localStorage.getItem(AUTH_STORAGE_KEY);
    if (!raw) {
      return null;
    }
    const parsed = JSON.parse(raw) as Partial<AuthSession>;
    if (!parsed.accessToken || !parsed.refreshToken) {
      return null;
    }
    return {
      accessToken: parsed.accessToken,
      refreshToken: parsed.refreshToken,
      accessExpiresAt: Number(parsed.accessExpiresAt || 0),
      refreshExpiresAt: Number(parsed.refreshExpiresAt || 0),
      username: parsed.username || 'admin',
      totpEnabled: Boolean(parsed.totpEnabled),
    };
  } catch {
    return null;
  }
}

export function saveAuthSessionFromToken(tokenResp: AuthTokenResponse): AuthSession {
  const now = Date.now();
  const session: AuthSession = {
    accessToken: tokenResp.accessToken,
    refreshToken: tokenResp.refreshToken,
    accessExpiresAt: now + Math.max(0, Number(tokenResp.expiresIn || 7200)) * 1000,
    refreshExpiresAt: now + Math.max(0, Number(tokenResp.refreshExpiresIn || 604800)) * 1000,
    username: tokenResp.username || 'admin',
    totpEnabled: Boolean(tokenResp.totpEnabled),
  };
  if (isBrowser()) {
    window.localStorage.setItem(AUTH_STORAGE_KEY, JSON.stringify(session));
    window.dispatchEvent(new CustomEvent(AUTH_UPDATED_EVENT, { detail: session }));
  }
  return session;
}

export function updateAuthSessionMeta(partial: Partial<Pick<AuthSession, 'username' | 'totpEnabled'>>): void {
  const current = getAuthSession();
  if (!current || !isBrowser()) {
    return;
  }
  const updated: AuthSession = {
    ...current,
    ...partial,
  };
  window.localStorage.setItem(AUTH_STORAGE_KEY, JSON.stringify(updated));
  window.dispatchEvent(new CustomEvent(AUTH_UPDATED_EVENT, { detail: updated }));
}

export function clearAuthSession(notify = true): void {
  if (!isBrowser()) {
    return;
  }
  window.localStorage.removeItem(AUTH_STORAGE_KEY);
  if (notify) {
    window.dispatchEvent(new CustomEvent(AUTH_EXPIRED_EVENT));
  }
}

export function isAccessTokenValid(session: AuthSession | null, bufferMs = 0): boolean {
  if (!session || !session.accessToken) {
    return false;
  }
  return session.accessExpiresAt - bufferMs > Date.now();
}

export function isRefreshTokenValid(session: AuthSession | null): boolean {
  if (!session || !session.refreshToken) {
    return false;
  }
  return session.refreshExpiresAt > Date.now() + 5000;
}

export function isAccessTokenExpiringSoon(bufferMs = ACCESS_REFRESH_BUFFER_MS): boolean {
  const session = getAuthSession();
  if (!session) {
    return false;
  }
  return !isAccessTokenValid(session, bufferMs);
}

export async function ensureValidAccessToken(forceRefresh = false): Promise<string | null> {
  const session = getAuthSession();
  if (!session) {
    return null;
  }

  if (!forceRefresh && isAccessTokenValid(session, ACCESS_REFRESH_BUFFER_MS)) {
    return session.accessToken;
  }

  if (!isRefreshTokenValid(session)) {
    clearAuthSession(true);
    return null;
  }

  if (!refreshInFlightPromise) {
    refreshInFlightPromise = executeSingleFlightRefresh(session.refreshToken).finally(function resetLock() {
      refreshInFlightPromise = null;
    });
  }

  return refreshInFlightPromise;
}

async function executeSingleFlightRefresh(refreshToken: string): Promise<string | null> {
  try {
    const resp = await bareRefreshClient.post<ApiResponse<AuthTokenResponse>>('/api/auth/refresh', {
      refreshToken,
    });
    const body = resp.data;
    if (body && body.code === 200 && body.data && body.data.accessToken) {
      const nextSession = saveAuthSessionFromToken(body.data);
      return nextSession.accessToken;
    }
    clearAuthSession(true);
    return null;
  } catch (err: unknown) {
    const axiosErr = err as { response?: { status?: number; data?: { code?: number } } };
    const httpStatus = axiosErr?.response?.status;
    const bizCode = axiosErr?.response?.data?.code;
    if (httpStatus === 401 || bizCode === 401) {
      clearAuthSession(true);
      return null;
    }
    // 网络抖动时：若当前 Access Token 尚未硬过期则降级保留，否则视为不可用
    const latest = getAuthSession();
    if (isAccessTokenValid(latest, 0)) {
      return latest!.accessToken;
    }
    clearAuthSession(true);
    return null;
  }
}
