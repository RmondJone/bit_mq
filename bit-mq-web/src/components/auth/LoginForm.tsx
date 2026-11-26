'use client';

import React, { useState } from 'react';
import { useRouter } from 'next/navigation';
import { Lock, User, Eye, EyeOff, ShieldCheck, KeyRound, ArrowLeft, AlertCircle } from 'lucide-react';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import { useAuth } from '@/components/auth/AuthProvider';

// 注释：管理员登录与 2FA 二次验证表单组件
// 时间：2026/11/26
// 作者：BitQuant
export function LoginForm() {
  const router = useRouter();
  const { completeAuthSession } = useAuth();

  const [step, setStep] = useState<'CREDENTIALS' | 'TOTP'>('CREDENTIALS');
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);

  const [tempToken, setTempToken] = useState('');
  const [totpCode, setTotpCode] = useState('');

  const [submitting, setSubmitting] = useState(false);
  const [errorMsg, setErrorMsg] = useState('');

  // 注释：处理第一阶段用户名密码登录
  async function handleCredentialLogin(e: React.FormEvent) {
    e.preventDefault();
    setErrorMsg('');

    if (!username.trim() || !password) {
      setErrorMsg('请输入用户名和登录密码');
      return;
    }

    setSubmitting(true);
    try {
      const res = await NetWorkController.login({
        username: username.trim(),
        password,
      });
      if (res?.code !== 200 || !res.data) {
        setErrorMsg(res?.message || '用户名或密码错误');
        return;
      }

      if (res.data.requires2fa) {
        setTempToken(res.data.tempToken || '');
        setTotpCode('');
        setStep('TOTP');
        return;
      }

      if (res.data.accessToken && res.data.refreshToken) {
        completeAuthSession({
          accessToken: res.data.accessToken,
          refreshToken: res.data.refreshToken,
          expiresIn: res.data.expiresIn || 7200,
          refreshExpiresIn: res.data.refreshExpiresIn || 604800,
          username: res.data.username || username.trim(),
          totpEnabled: Boolean(res.data.totpEnabled),
        });
        router.replace('/');
      } else {
        setErrorMsg('服务端未返回有效登录令牌');
      }
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : '登录请求失败';
      setErrorMsg(msg);
    } finally {
      setSubmitting(false);
    }
  }

  // 注释：处理第二阶段 2FA 动态码验证
  async function handleTotpVerify(e: React.FormEvent) {
    e.preventDefault();
    setErrorMsg('');

    const cleanedCode = totpCode.replace(/\s+/g, '');
    if (!/^\d{6}$/.test(cleanedCode)) {
      setErrorMsg('请输入 6 位数字动态验证码');
      return;
    }

    setSubmitting(true);
    try {
      const res = await NetWorkController.verifyLogin2Fa({
        tempToken,
        code: cleanedCode,
      });
      if (res?.code !== 200 || !res.data?.accessToken) {
        setErrorMsg(res?.message || '2FA 动态验证码错误');
        return;
      }
      completeAuthSession(res.data);
      router.replace('/');
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : '2FA 校验失败';
      setErrorMsg(msg);
    } finally {
      setSubmitting(false);
    }
  }

  // 注释：返回账号密码输入阶段
  function handleBackToCredentials() {
    setStep('CREDENTIALS');
    setTempToken('');
    setTotpCode('');
    setErrorMsg('');
  }

  // 注释：渲染账号密码输入表单
  function renderCredentialsStep() {
    return (
      <form onSubmit={handleCredentialLogin} className="p-7 space-y-4">
        {errorMsg && (
          <div className="flex items-center gap-2 p-3 rounded-lg bg-rose-500/10 border border-rose-500/40 text-xs text-rose-300">
            <AlertCircle className="w-4 h-4 flex-shrink-0" />
            <span>{errorMsg}</span>
          </div>
        )}

        <div>
          <label className="block text-xs font-medium text-gray-300 mb-1.5">管理员用户名</label>
          <div className="relative">
            <User className="w-4 h-4 text-gray-500 absolute left-3 top-1/2 -translate-y-1/2" />
            <input
              type="text"
              value={username}
              onChange={(e) => setUsername(e.target.value)}
              placeholder="输入用户名"
              autoComplete="username"
              autoFocus
              required
              className="w-full bg-[#0b0e11] border border-[#2b3139] focus:border-yellow-500 rounded-lg pl-9 pr-3 py-2.5 text-sm text-white placeholder-gray-600 focus:outline-none transition-colors"
            />
          </div>
        </div>

        <div>
          <label className="block text-xs font-medium text-gray-300 mb-1.5">登录密码</label>
          <div className="relative">
            <Lock className="w-4 h-4 text-gray-500 absolute left-3 top-1/2 -translate-y-1/2" />
            <input
              type={showPassword ? 'text' : 'password'}
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder="输入登录密码"
              autoComplete="current-password"
              required
              className="w-full bg-[#0b0e11] border border-[#2b3139] focus:border-yellow-500 rounded-lg pl-9 pr-10 py-2.5 text-sm text-white placeholder-gray-600 focus:outline-none transition-colors"
            />
            <button
              type="button"
              onClick={() => setShowPassword(!showPassword)}
              className="absolute right-3 top-1/2 -translate-y-1/2 text-gray-500 hover:text-gray-300"
              aria-label="切换密码可见"
            >
              {showPassword ? <EyeOff className="w-4 h-4" /> : <Eye className="w-4 h-4" />}
            </button>
          </div>
        </div>

        <div className="flex items-center justify-between text-[11px] text-gray-400 pt-1">
          <span className="flex items-center gap-1.5">
            <ShieldCheck className="w-3.5 h-3.5 text-emerald-400" />
            登录成功后默认启用 7 天活跃自动续签
          </span>
        </div>

        <button
          type="submit"
          disabled={submitting}
          className="w-full py-2.5 px-4 bg-yellow-500 hover:bg-yellow-400 text-[#0b0e11] font-bold text-sm rounded-lg shadow-lg transition-all disabled:opacity-50 mt-2"
        >
          {submitting ? '正在校验身份...' : '登录控制面板'}
        </button>
      </form>
    );
  }

  // 注释：渲染 2FA 动态码验证表单
  function renderTotpStep() {
    return (
      <form onSubmit={handleTotpVerify} className="p-7 space-y-4">
        {errorMsg && (
          <div className="flex items-center gap-2 p-3 rounded-lg bg-rose-500/10 border border-rose-500/40 text-xs text-rose-300">
            <AlertCircle className="w-4 h-4 flex-shrink-0" />
            <span>{errorMsg}</span>
          </div>
        )}

        <div className="p-3.5 rounded-lg bg-cyan-500/10 border border-cyan-500/30 text-xs text-cyan-200 leading-relaxed">
          账号 <span className="font-bold text-white">{username}</span> 已开启 TOTP 双重认证，请打开身份验证器 App 输入当前 6 位动态验证码。
        </div>

        <div>
          <label className="block text-xs font-medium text-gray-300 mb-1.5">6 位 2FA 动态验证码</label>
          <div className="relative">
            <KeyRound className="w-4 h-4 text-gray-500 absolute left-3 top-1/2 -translate-y-1/2" />
            <input
              type="text"
              inputMode="numeric"
              maxLength={6}
              value={totpCode}
              onChange={(e) => setTotpCode(e.target.value.replace(/\D/g, '').slice(0, 6))}
              placeholder="000000"
              autoFocus
              required
              className="w-full bg-[#0b0e11] border border-[#2b3139] focus:border-cyan-400 rounded-lg pl-9 pr-3 py-2.5 text-center text-lg tracking-[0.45em] font-mono text-white placeholder-gray-600 focus:outline-none transition-colors"
            />
          </div>
        </div>

        <button
          type="submit"
          disabled={submitting || totpCode.length !== 6}
          className="w-full py-2.5 px-4 bg-cyan-500 hover:bg-cyan-400 text-[#0b0e11] font-bold text-sm rounded-lg shadow-lg transition-all disabled:opacity-50"
        >
          {submitting ? '正在验证动态码...' : '验证 2FA 并进入面板'}
        </button>

        <button
          type="button"
          onClick={handleBackToCredentials}
          className="w-full flex items-center justify-center gap-1.5 py-2 text-xs text-gray-400 hover:text-white transition-colors"
        >
          <ArrowLeft className="w-3.5 h-3.5" />
          返回重新输入账号密码
        </button>
      </form>
    );
  }

  return (
    <div className="w-full max-w-md bg-[#181a20] border border-[#2b3139] rounded-2xl shadow-2xl overflow-hidden">
      <div className="px-7 pt-7 pb-5 border-b border-[#2b3139] bg-gradient-to-b from-yellow-500/10 to-transparent">
        <div className="flex items-center gap-3">
          <div className="w-10 h-10 rounded-xl bg-yellow-500/15 border border-yellow-500/40 flex items-center justify-center">
            <span className="text-yellow-400 font-extrabold text-xl">₿</span>
          </div>
          <div>
            <h1 className="text-lg font-bold text-white tracking-wide">BitQuant Brain</h1>
            <p className="text-xs text-gray-400">
              {step === 'CREDENTIALS' ? '安全身份验证 · 管理员登录' : '双重安全认证 · 2FA 动态口令校验'}
            </p>
          </div>
        </div>
      </div>

      {step === 'CREDENTIALS' ? renderCredentialsStep() : renderTotpStep()}
    </div>
  );
}
