'use client';

import React, { useEffect, useState } from 'react';
import QRCode from 'qrcode';
import {
  ShieldCheck,
  Lock,
  KeyRound,
  Copy,
  Check,
  QrCode,
  ShieldAlert,
  UserCheck,
  Save,
  RefreshCw,
} from 'lucide-react';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import { useModal } from '@/components/common/ModalContext';
import { useAuth } from '@/components/auth/AuthProvider';
import type { AuthProfileResponse, TotpSetupResponse } from '@/lib/modules/auth/models/response/authProfile.response';

interface Props {
  isOpen: boolean;
}

// 注释：系统设置 - 账户安全、密码修改与 TOTP 2FA 管理页签
// 时间：2026/11/26
// 作者：BitQuant
export function AccountSecurityTab({ isOpen }: Props) {
  const modal = useModal();
  const { completeAuthSession, syncProfileMeta } = useAuth();

  const [loadingProfile, setLoadingProfile] = useState(false);
  const [profile, setProfile] = useState<AuthProfileResponse | null>(null);

  // 修改用户名/密码表单状态
  const [currentPassword, setCurrentPassword] = useState('');
  const [newUsername, setNewUsername] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [confirmNewPassword, setConfirmNewPassword] = useState('');
  const [passwordTotpCode, setPasswordTotpCode] = useState('');
  const [savingPassword, setSavingPassword] = useState(false);

  // 开启 2FA 流程状态
  const [setupPassword, setSetupPassword] = useState('');
  const [setupData, setSetupData] = useState<TotpSetupResponse | null>(null);
  const [qrDataUrl, setQrDataUrl] = useState('');
  const [enableCode, setEnableCode] = useState('');
  const [copiedSecret, setCopiedSecret] = useState(false);
  const [processing2Fa, setProcessing2Fa] = useState(false);

  // 关闭 2FA 流程状态
  const [showDisablePanel, setShowDisablePanel] = useState(false);
  const [disablePassword, setDisablePassword] = useState('');
  const [disableCode, setDisableCode] = useState('');

  useEffect(
    function loadProfileOnOpen() {
      if (isOpen) {
        fetchProfile();
      }
    },
    [isOpen]
  );

  // 注释：拉取当前管理员安全资料
  async function fetchProfile() {
    setLoadingProfile(true);
    try {
      const res = await NetWorkController.getAuthProfile();
      if (res?.code === 200 && res.data) {
        setProfile(res.data);
        setNewUsername(res.data.username || '');
        syncProfileMeta({
          username: res.data.username,
          totpEnabled: Boolean(res.data.totpEnabled),
        });
      }
    } catch (err: unknown) {
      console.warn('获取账户安全资料失败:', err);
    } finally {
      setLoadingProfile(false);
    }
  }

  // 注释：提交修改用户名与密码
  async function handleUpdatePassword(e: React.FormEvent) {
    e.preventDefault();
    if (!currentPassword) {
      await modal.error('请输入当前登录密码', '校验失败');
      return;
    }
    if (newUsername.trim() && !/^[a-zA-Z0-9_.-]{3,32}$/.test(newUsername.trim())) {
      await modal.error('用户名需为 3~32 位字母、数字、下划线、点或短横线', '校验失败');
      return;
    }
    if (newPassword.length < 8 || newPassword.length > 64) {
      await modal.error('新密码长度需在 8~64 位之间', '校验失败');
      return;
    }
    if (newPassword !== confirmNewPassword) {
      await modal.error('两次输入的新密码不一致', '校验失败');
      return;
    }
    if (profile?.totpEnabled && !/^\d{6}$/.test(passwordTotpCode.trim())) {
      await modal.error('当前已开启 2FA，请输入 6 位动态验证码', '校验失败');
      return;
    }

    setSavingPassword(true);
    try {
      const res = await NetWorkController.updatePassword({
        currentPassword,
        newUsername: newUsername.trim() || undefined,
        newPassword,
        totpCode: profile?.totpEnabled ? passwordTotpCode.trim() : undefined,
      });
      if (res?.code !== 200 || !res.data?.accessToken) {
        await modal.error(res?.message || '修改失败', '操作异常');
        return;
      }

      completeAuthSession(res.data);
      setCurrentPassword('');
      setNewPassword('');
      setConfirmNewPassword('');
      setPasswordTotpCode('');
      await fetchProfile();
      await modal.success('登录凭证已更新！其他设备的历史登录状态已自动吊销。', '修改成功');
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : '修改密码失败';
      await modal.error(msg, '操作异常');
    } finally {
      setSavingPassword(false);
    }
  }

  // 注释：发起 2FA 绑定并生成二维码 DataURL
  async function handleStartSetup2Fa(e: React.FormEvent) {
    e.preventDefault();
    if (!setupPassword) {
      await modal.error('请先输入当前登录密码以验证身份', '校验失败');
      return;
    }
    setProcessing2Fa(true);
    try {
      const res = await NetWorkController.setup2Fa({ currentPassword: setupPassword });
      if (res?.code !== 200 || !res.data?.otpauthUri) {
        await modal.error(res?.message || '生成 2FA 密钥失败', '操作异常');
        return;
      }
      const qrImage = await QRCode.toDataURL(res.data.otpauthUri, {
        width: 180,
        margin: 2,
        color: {
          dark: '#0b0e11',
          light: '#ffffff',
        },
      });
      setSetupData(res.data);
      setQrDataUrl(qrImage);
      setEnableCode('');
      setSetupPassword('');
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : '初始化 2FA 失败';
      await modal.error(msg, '操作异常');
    } finally {
      setProcessing2Fa(false);
    }
  }

  // 注释：确认 6 位动态码并开启 2FA
  async function handleConfirmEnable2Fa(e: React.FormEvent) {
    e.preventDefault();
    const cleaned = enableCode.replace(/\D/g, '');
    if (cleaned.length !== 6) {
      await modal.error('请输入 6 位数字动态验证码', '校验失败');
      return;
    }

    setProcessing2Fa(true);
    try {
      const res = await NetWorkController.enable2Fa({ code: cleaned });
      if (res?.code !== 200) {
        await modal.error(res?.message || '动态验证码校验失败', '绑定失败');
        return;
      }
      setSetupData(null);
      setQrDataUrl('');
      setEnableCode('');
      syncProfileMeta({ totpEnabled: true });
      await fetchProfile();
      await modal.success('TOTP 2FA 双重认证已正式开启！下次登录需校验动态验证码。', '2FA 已开启');
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : '启用 2FA 失败';
      await modal.error(msg, '绑定失败');
    } finally {
      setProcessing2Fa(false);
    }
  }

  // 注释：验证密码与动态码后关闭 2FA
  async function handleDisable2Fa(e: React.FormEvent) {
    e.preventDefault();
    const cleaned = disableCode.replace(/\D/g, '');
    if (!disablePassword || cleaned.length !== 6) {
      await modal.error('请输入当前密码与 6 位动态验证码', '校验失败');
      return;
    }

    setProcessing2Fa(true);
    try {
      const res = await NetWorkController.disable2Fa({
        currentPassword: disablePassword,
        code: cleaned,
      });
      if (res?.code !== 200) {
        await modal.error(res?.message || '关闭 2FA 失败', '操作异常');
        return;
      }
      setShowDisablePanel(false);
      setDisablePassword('');
      setDisableCode('');
      syncProfileMeta({ totpEnabled: false });
      await fetchProfile();
      await modal.success('已关闭 TOTP 2FA 双重认证。', '2FA 已解除');
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : '关闭 2FA 失败';
      await modal.error(msg, '操作异常');
    } finally {
      setProcessing2Fa(false);
    }
  }

  // 注释：复制 Base32 手动绑定密钥
  async function handleCopySecret() {
    if (!setupData?.secret) {
      return;
    }
    try {
      await navigator.clipboard.writeText(setupData.secret);
      setCopiedSecret(true);
      window.setTimeout(function resetCopied() {
        setCopiedSecret(false);
      }, 2000);
    } catch {
      await modal.info('请手动选中并复制密钥：' + setupData.secret, '复制提示');
    }
  }

  // 注释：渲染当前管理员账户概览卡片
  function renderAccountSummary() {
    return (
      <div className="bg-gray-900/70 border border-gray-800 rounded-lg p-4 flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-3">
          <div className="w-10 h-10 rounded-lg bg-emerald-500/10 border border-emerald-500/30 flex items-center justify-center">
            <UserCheck className="w-5 h-5 text-emerald-400" />
          </div>
          <div>
            <div className="flex items-center gap-2">
              <span className="text-sm font-bold text-white">{profile?.username || 'admin'}</span>
              {profile?.totpEnabled ? (
                <span className="px-2 py-0.5 rounded bg-emerald-500/15 text-emerald-300 border border-emerald-500/30 text-[10px] font-semibold">
                  2FA 已开启
                </span>
              ) : (
                <span className="px-2 py-0.5 rounded bg-amber-500/15 text-amber-300 border border-amber-500/30 text-[10px] font-semibold">
                  2FA 未开启
                </span>
              )}
            </div>
            <div className="text-[11px] text-gray-400 mt-0.5">
              最近登录：{profile?.lastLoginTime || '当前会话'} · 会话已开启 7 天滑动自动续签
            </div>
          </div>
        </div>
        <button
          type="button"
          onClick={fetchProfile}
          disabled={loadingProfile}
          className="flex items-center gap-1 px-2.5 py-1.5 rounded bg-gray-800 hover:bg-gray-700 text-gray-300 text-xs border border-gray-700 transition-all"
        >
          <RefreshCw className={`w-3.5 h-3.5 ${loadingProfile ? 'animate-spin' : ''}`} />
          刷新状态
        </button>
      </div>
    );
  }

  // 注释：渲染用户名与密码修改表单
  function renderPasswordSection() {
    return (
      <form onSubmit={handleUpdatePassword} className="bg-gray-900/50 border border-gray-800 rounded-lg p-4 space-y-3">
        <div className="flex items-center gap-2 text-sm font-semibold text-white">
          <Lock className="w-4 h-4 text-yellow-400" />
          <span>修改管理员用户名与登录密码</span>
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-2 gap-3 text-xs">
          <div>
            <label className="block text-gray-400 mb-1">当前密码</label>
            <input
              type="password"
              value={currentPassword}
              onChange={(e) => setCurrentPassword(e.target.value)}
              placeholder="请输入当前密码"
              autoComplete="current-password"
              className="w-full bg-gray-950 border border-gray-700 rounded p-2 text-white placeholder-gray-600 focus:outline-none focus:border-yellow-500"
            />
          </div>
          <div>
            <label className="block text-gray-400 mb-1">管理员用户名</label>
            <input
              type="text"
              value={newUsername}
              onChange={(e) => setNewUsername(e.target.value)}
              placeholder="3-32位字母/数字/下划线"
              className="w-full bg-gray-950 border border-gray-700 rounded p-2 text-white placeholder-gray-600 focus:outline-none focus:border-yellow-500"
            />
          </div>
          <div>
            <label className="block text-gray-400 mb-1">新登录密码</label>
            <input
              type="password"
              value={newPassword}
              onChange={(e) => setNewPassword(e.target.value)}
              placeholder="至少 8 位新密码"
              autoComplete="new-password"
              className="w-full bg-gray-950 border border-gray-700 rounded p-2 text-white placeholder-gray-600 focus:outline-none focus:border-yellow-500"
            />
          </div>
          <div>
            <label className="block text-gray-400 mb-1">确认新密码</label>
            <input
              type="password"
              value={confirmNewPassword}
              onChange={(e) => setConfirmNewPassword(e.target.value)}
              placeholder="再次输入新密码"
              autoComplete="new-password"
              className="w-full bg-gray-950 border border-gray-700 rounded p-2 text-white placeholder-gray-600 focus:outline-none focus:border-yellow-500"
            />
          </div>
        </div>

        {profile?.totpEnabled && (
          <div className="text-xs">
            <label className="block text-cyan-300 mb-1">2FA 动态验证码（已开启双重认证，改密需验证）</label>
            <input
              type="text"
              inputMode="numeric"
              maxLength={6}
              value={passwordTotpCode}
              onChange={(e) => setPasswordTotpCode(e.target.value.replace(/\D/g, '').slice(0, 6))}
              placeholder="输入 6 位动态验证码"
              className="w-full sm:w-56 bg-gray-950 border border-cyan-700/60 rounded p-2 text-white font-mono tracking-widest placeholder-gray-600 focus:outline-none focus:border-cyan-400"
            />
          </div>
        )}

        <div className="flex items-center justify-between pt-2 border-t border-gray-800/80">
          <span className="text-[11px] text-gray-500">修改密码后将自动签发新令牌，并使历史其他设备登录失效</span>
          <button
            type="submit"
            disabled={savingPassword}
            className="flex items-center gap-1.5 px-4 py-1.5 bg-yellow-500 hover:bg-yellow-400 text-[#0b0e11] text-xs font-bold rounded shadow transition-all disabled:opacity-50"
          >
            <Save className="w-3.5 h-3.5" />
            {savingPassword ? '正在保存...' : '保存新密码'}
          </button>
        </div>
      </form>
    );
  }

  // 注释：渲染 2FA 绑定/解绑管理区域
  function renderTotpSection() {
    return (
      <div className="bg-gray-900/50 border border-gray-800 rounded-lg p-4 space-y-3">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2 text-sm font-semibold text-white">
            <KeyRound className="w-4 h-4 text-cyan-400" />
            <span>TOTP 2FA 双重认证 (Google / Microsoft Authenticator)</span>
          </div>
        </div>

        {profile?.totpEnabled ? (
          <div className="space-y-3">
            <div className="flex flex-wrap items-center justify-between gap-2 p-3 rounded-lg bg-emerald-500/10 border border-emerald-500/30 text-xs">
              <div className="flex items-center gap-2 text-emerald-300">
                <ShieldCheck className="w-4 h-4" />
                <span>当前账户已受 TOTP 动态口令保护，每次登录必须验证 6 位动态码。</span>
              </div>
              <button
                type="button"
                onClick={() => setShowDisablePanel(!showDisablePanel)}
                className="px-3 py-1 rounded bg-rose-500/20 hover:bg-rose-500/30 text-rose-300 border border-rose-500/40 font-semibold transition-all"
              >
                {showDisablePanel ? '取消关闭' : '关闭 2FA'}
              </button>
            </div>

            {showDisablePanel && (
              <form onSubmit={handleDisable2Fa} className="p-3 rounded-lg bg-gray-950 border border-rose-500/30 space-y-3 text-xs">
                <div className="flex items-center gap-1.5 text-rose-300 font-medium">
                  <ShieldAlert className="w-4 h-4" />
                  <span>关闭 2FA 将降低账户安全性，请验证当前密码与 6 位动态码：</span>
                </div>
                <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                  <input
                    type="password"
                    value={disablePassword}
                    onChange={(e) => setDisablePassword(e.target.value)}
                    placeholder="当前登录密码"
                    className="bg-gray-900 border border-gray-700 rounded p-2 text-white placeholder-gray-600 focus:outline-none focus:border-rose-500"
                  />
                  <input
                    type="text"
                    inputMode="numeric"
                    maxLength={6}
                    value={disableCode}
                    onChange={(e) => setDisableCode(e.target.value.replace(/\D/g, '').slice(0, 6))}
                    placeholder="6 位动态验证码"
                    className="bg-gray-900 border border-gray-700 rounded p-2 text-white font-mono tracking-widest placeholder-gray-600 focus:outline-none focus:border-rose-500"
                  />
                </div>
                <div className="flex justify-end">
                  <button
                    type="submit"
                    disabled={processing2Fa}
                    className="px-4 py-1.5 rounded bg-rose-600 hover:bg-rose-500 text-white font-bold transition-all disabled:opacity-50"
                  >
                    {processing2Fa ? '正在关闭...' : '确认关闭 2FA'}
                  </button>
                </div>
              </form>
            )}
          </div>
        ) : !setupData ? (
          <form onSubmit={handleStartSetup2Fa} className="space-y-3 text-xs">
            <p className="text-gray-400 leading-relaxed">
              开启后，每次登录系统时除用户名密码外，还需输入手机验证器 App 生成的 6 位动态口令。请先验证当前登录密码以生成专属绑定二维码。
            </p>
            <div className="flex flex-wrap items-center gap-2">
              <input
                type="password"
                value={setupPassword}
                onChange={(e) => setSetupPassword(e.target.value)}
                placeholder="输入当前登录密码"
                className="flex-1 min-w-[200px] bg-gray-950 border border-gray-700 rounded p-2 text-white placeholder-gray-600 focus:outline-none focus:border-cyan-500"
              />
              <button
                type="submit"
                disabled={processing2Fa}
                className="flex items-center gap-1.5 px-4 py-2 bg-cyan-500 hover:bg-cyan-400 text-[#0b0e11] font-bold rounded transition-all disabled:opacity-50"
              >
                <QrCode className="w-4 h-4" />
                {processing2Fa ? '正在生成...' : '生成 2FA 绑定二维码'}
              </button>
            </div>
          </form>
        ) : (
          <form onSubmit={handleConfirmEnable2Fa} className="p-3.5 rounded-lg bg-gray-950 border border-cyan-500/40 space-y-3 text-xs">
            <div className="flex flex-col sm:flex-row items-center gap-4">
              {qrDataUrl && (
                <div className="p-2 bg-white rounded-lg flex-shrink-0">
                  <img src={qrDataUrl} alt="BitQuant 2FA 二维码" className="w-36 h-36" />
                </div>
              )}
              <div className="space-y-2 flex-1">
                <p className="text-gray-200 font-medium">
                  1. 使用 Google Authenticator / Microsoft Authenticator 扫描左侧二维码
                </p>
                <p className="text-gray-400">2. 如无法扫码，可手动输入以下 Base32 密钥：</p>
                <div className="flex items-center gap-2 bg-gray-900 border border-gray-700 rounded px-2.5 py-1.5 font-mono text-[11px] text-cyan-300 break-all">
                  <span className="flex-1">{setupData.secret}</span>
                  <button
                    type="button"
                    onClick={handleCopySecret}
                    className="flex items-center gap-1 px-2 py-0.5 rounded bg-gray-800 hover:bg-gray-700 text-gray-200 flex-shrink-0"
                  >
                    {copiedSecret ? <Check className="w-3 h-3 text-emerald-400" /> : <Copy className="w-3 h-3" />}
                    {copiedSecret ? '已复制' : '复制'}
                  </button>
                </div>
              </div>
            </div>

            <div className="flex flex-wrap items-center gap-2 pt-2 border-t border-gray-800">
              <input
                type="text"
                inputMode="numeric"
                maxLength={6}
                value={enableCode}
                onChange={(e) => setEnableCode(e.target.value.replace(/\D/g, '').slice(0, 6))}
                placeholder="输入验证器生成的 6 位动态码"
                className="flex-1 min-w-[200px] bg-gray-900 border border-gray-700 rounded p-2 text-white font-mono tracking-widest placeholder-gray-600 focus:outline-none focus:border-cyan-400"
              />
              <button
                type="button"
                onClick={() => {
                  setSetupData(null);
                  setQrDataUrl('');
                }}
                className="px-3 py-2 rounded bg-gray-800 hover:bg-gray-700 text-gray-300"
              >
                取消
              </button>
              <button
                type="submit"
                disabled={processing2Fa || enableCode.length !== 6}
                className="px-4 py-2 rounded bg-emerald-500 hover:bg-emerald-400 text-[#0b0e11] font-bold disabled:opacity-50"
              >
                {processing2Fa ? '正在验证...' : '验证并开启 2FA'}
              </button>
            </div>
          </form>
        )}
      </div>
    );
  }

  return (
    <div className="space-y-4">
      {renderAccountSummary()}
      {renderPasswordSection()}
      {renderTotpSection()}
    </div>
  );
}
