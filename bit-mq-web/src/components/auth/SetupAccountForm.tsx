'use client';

import React, { useState } from 'react';
import { useRouter } from 'next/navigation';
import { ShieldPlus, Eye, EyeOff, Lock, User, AlertCircle, CheckCircle2 } from 'lucide-react';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import { useAuth } from '@/components/auth/AuthProvider';

// 注释：首次进入系统的管理员账号强制初始化表单组件
// 时间：2026/11/26
// 作者：BitQuant
export function SetupAccountForm() {
  const router = useRouter();
  const { completeAuthSession } = useAuth();

  const [username, setUsername] = useState('admin');
  const [password, setPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [errorMsg, setErrorMsg] = useState('');

  // 注释：计算密码强度提示
  function getPasswordStrengthLabel(): { label: string; colorClass: string } {
    if (!password) {
      return { label: '请输入至少 8 位密码', colorClass: 'text-gray-500' };
    }
    if (password.length < 8) {
      return { label: '密码长度不足 8 位', colorClass: 'text-rose-400' };
    }
    const hasMixed = /[A-Z]/.test(password) && /[a-z]/.test(password) && /\d/.test(password);
    const hasSymbol = /[^A-Za-z0-9]/.test(password);
    if (password.length >= 12 && hasMixed && hasSymbol) {
      return { label: '强度：极强', colorClass: 'text-emerald-400' };
    }
    if (hasMixed || password.length >= 10) {
      return { label: '强度：良好', colorClass: 'text-yellow-400' };
    }
    return { label: '强度：一般（建议包含大小写字母与数字）', colorClass: 'text-amber-400' };
  }

  // 注释：提交初始化管理员账户请求
  async function handleSetupSubmit(e: React.FormEvent) {
    e.preventDefault();
    setErrorMsg('');

    const trimmedUser = username.trim();
    if (!/^[a-zA-Z0-9_.-]{3,32}$/.test(trimmedUser)) {
      setErrorMsg('用户名需为 3~32 位字母、数字、下划线、点或短横线');
      return;
    }
    if (password.length < 8 || password.length > 64) {
      setErrorMsg('登录密码长度需在 8~64 位之间');
      return;
    }
    if (password !== confirmPassword) {
      setErrorMsg('两次输入的密码不一致');
      return;
    }

    setSubmitting(true);
    try {
      const res = await NetWorkController.setupInitialAuth({
        username: trimmedUser,
        password,
      });
      if (res?.code !== 200 || !res.data?.accessToken) {
        setErrorMsg(res?.message || '管理员初始化失败');
        return;
      }
      completeAuthSession(res.data);
      router.replace('/');
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : '初始化请求失败';
      setErrorMsg(msg);
    } finally {
      setSubmitting(false);
    }
  }

  const strength = getPasswordStrengthLabel();
  const isPasswordMatch = confirmPassword.length > 0 && password === confirmPassword;

  return (
    <div className="w-full max-w-md bg-[#181a20] border border-[#2b3139] rounded-2xl shadow-2xl overflow-hidden">
      <div className="px-7 pt-7 pb-5 border-b border-[#2b3139] bg-gradient-to-b from-yellow-500/10 to-transparent">
        <div className="flex items-center gap-3 mb-3">
          <div className="w-10 h-10 rounded-xl bg-yellow-500/15 border border-yellow-500/40 flex items-center justify-center">
            <ShieldPlus className="w-5 h-5 text-yellow-400" />
          </div>
          <div>
            <h1 className="text-lg font-bold text-white tracking-wide">首次安全初始化</h1>
            <p className="text-xs text-gray-400">BitQuant Brain 量化控制终端</p>
          </div>
        </div>
        <p className="text-xs text-gray-300 leading-relaxed">
          检测到当前系统尚未设置管理员凭证。为保障实盘账户与大模型密钥安全，请先设置管理员用户名与登录密码；进入面板后可在「系统设置」中随时修改密码或开启 2FA 双重认证。
        </p>
      </div>

      <form onSubmit={handleSetupSubmit} className="p-7 space-y-4">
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
              placeholder="3-32位字母、数字、下划线"
              autoComplete="username"
              required
              className="w-full bg-[#0b0e11] border border-[#2b3139] focus:border-yellow-500 rounded-lg pl-9 pr-3 py-2.5 text-sm text-white placeholder-gray-600 focus:outline-none transition-colors"
            />
          </div>
        </div>

        <div>
          <label className="block text-xs font-medium text-gray-300 mb-1.5">设置登录密码</label>
          <div className="relative">
            <Lock className="w-4 h-4 text-gray-500 absolute left-3 top-1/2 -translate-y-1/2" />
            <input
              type={showPassword ? 'text' : 'password'}
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder="至少 8 位高强度密码"
              autoComplete="new-password"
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
          <p className={`text-[11px] mt-1 ${strength.colorClass}`}>{strength.label}</p>
        </div>

        <div>
          <label className="block text-xs font-medium text-gray-300 mb-1.5">确认登录密码</label>
          <div className="relative">
            <Lock className="w-4 h-4 text-gray-500 absolute left-3 top-1/2 -translate-y-1/2" />
            <input
              type={showPassword ? 'text' : 'password'}
              value={confirmPassword}
              onChange={(e) => setConfirmPassword(e.target.value)}
              placeholder="请再次输入密码"
              autoComplete="new-password"
              required
              className="w-full bg-[#0b0e11] border border-[#2b3139] focus:border-yellow-500 rounded-lg pl-9 pr-9 py-2.5 text-sm text-white placeholder-gray-600 focus:outline-none transition-colors"
            />
            {isPasswordMatch && (
              <CheckCircle2 className="w-4 h-4 text-emerald-400 absolute right-3 top-1/2 -translate-y-1/2" />
            )}
          </div>
        </div>

        <button
          type="submit"
          disabled={submitting}
          className="w-full py-2.5 px-4 bg-yellow-500 hover:bg-yellow-400 text-[#0b0e11] font-bold text-sm rounded-lg shadow-lg transition-all disabled:opacity-50 mt-2"
        >
          {submitting ? '正在初始化安全凭证...' : '完成初始化并进入系统'}
        </button>
      </form>
    </div>
  );
}
