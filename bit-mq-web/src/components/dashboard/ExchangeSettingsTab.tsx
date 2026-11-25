'use client';

import React, { useState, useEffect } from 'react';
import {
  Key,
  RotateCcw,
  Save,
  Check,
  Edit2,
  AlertCircle,
  Activity,
  Sparkles,
  CheckCircle2,
  RefreshCw,
  Wallet,
  UserCheck,
  Shield,
} from 'lucide-react';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import type { ExchangeAccountResponse } from '@/lib/modules/quant/models/response/exchangeAccount.response';
import type { CheckExchangeResponse, ExchangeAccountInfo } from '@/lib/modules/quant/models/response/checkExchange.response';
import { useModal } from '@/components/common/ModalContext';

interface Props {
  isOpen: boolean;
  onRefresh: () => void;
}

interface ExchangeMeta {
  id: string;
  name: string;
  tag: string;
  defaultLabel: string;
  endpointHint: string;
}

interface ExchangeFormConfig {
  accountName: string;
  apiKey: string;
  secretKey: string;
  passphrase: string;
  isTestnet: number;
  hasApiKey: boolean;
  hasSecretKey: boolean;
  hasPassphrase: boolean;
  balanceUsdt: number;
  availableBalanceUsdt: number;
  status: string;
  isActive: boolean;
}

const MAINSTREAM_EXCHANGES: ExchangeMeta[] = [
  {
    id: 'BINANCE',
    name: 'Binance 币安',
    tag: 'USDT-M 永续合约 / fapi',
    defaultLabel: 'Binance 实盘主账户',
    endpointHint: '主网: fapi.binance.com · 测试网: testnet.binancefuture.com',
  },
  {
    id: 'OKX',
    name: 'OKX 欧易',
    tag: 'V5 统一账户 SWAP 永续',
    defaultLabel: 'OKX 实盘主账户',
    endpointHint: '统一端点: www.okx.com (测试网自动附加 x-simulated-trading)',
  },
  {
    id: 'BYBIT',
    name: 'Bybit',
    tag: 'V5 统一交易账户 Linear',
    defaultLabel: 'Bybit 实盘主账户',
    endpointHint: '主网: api.bybit.com · 测试网: api-testnet.bybit.com',
  },
];

function createDefaultConfigMap(): Record<string, ExchangeFormConfig> {
  const map: Record<string, ExchangeFormConfig> = {};
  for (const meta of MAINSTREAM_EXCHANGES) {
    map[meta.id] = {
      accountName: meta.defaultLabel,
      apiKey: '',
      secretKey: '',
      passphrase: '',
      isTestnet: 0,
      hasApiKey: false,
      hasSecretKey: false,
      hasPassphrase: false,
      balanceUsdt: 0,
      availableBalanceUsdt: 0,
      status: 'INACTIVE',
      isActive: false,
    };
  }
  return map;
}

// 注释：交易所多账户配置、单选实盘接入、连通性测试及实时账户资产/用户信息看板组件
// 时间：2026/11/25
// 作者：郭翰林
export function ExchangeSettingsTab({ isOpen, onRefresh }: Props) {
  const modal = useModal();

  // 当前唯一选中的实盘接入交易所 (最多只能选择 1 家)
  const [selectedActiveExchange, setSelectedActiveExchange] = useState<string>('BINANCE');
  const [appliedActiveExchange, setAppliedActiveExchange] = useState<string>('');

  // 当前正在下方表单编辑的交易所 (可同时配置 3 家)
  const [editingExchange, setEditingExchange] = useState<string>('BINANCE');
  const [formAccountName, setFormAccountName] = useState('');
  const [formApiKey, setFormApiKey] = useState('');
  const [formSecretKey, setFormSecretKey] = useState('');
  const [formPassphrase, setFormPassphrase] = useState('');
  const [formIsTestnet, setFormIsTestnet] = useState(0);

  // 3 家交易所已保存配置映射、连通性结果映射、实时账户信息映射
  const [exchangeConfigMap, setExchangeConfigMap] = useState<Record<string, ExchangeFormConfig>>(createDefaultConfigMap);
  const [checkResultMap, setCheckResultMap] = useState<Record<string, CheckExchangeResponse | null>>({});
  const [accountInfoMap, setAccountInfoMap] = useState<Record<string, ExchangeAccountInfo | null>>({});

  const [saving, setSaving] = useState(false);
  const [applyingActive, setApplyingActive] = useState(false);
  const [testingConn, setTestingConn] = useState(false);
  const [queryingInfo, setQueryingInfo] = useState(false);

  useEffect(() => {
    if (isOpen) {
      loadExchangeSettings();
    }
  }, [isOpen]);

  // 注释：加载 3 家交易所配置列表与当前实盘接入选择
  // 时间：2026/11/25
  // 作者：郭翰林
  async function loadExchangeSettings(preferredEditId?: string) {
    try {
      const [listRes, strategyRes] = await Promise.all([
        NetWorkController.getExchangeList(),
        NetWorkController.getStrategyStatus(),
      ]);

      const nextMap = createDefaultConfigMap();
      const accounts: ExchangeAccountResponse[] = listRes?.data || [];

      for (const acc of accounts) {
        const type = (acc.exchangeType || '').toUpperCase();
        if (!nextMap[type]) continue;
        nextMap[type] = {
          accountName: acc.accountName || nextMap[type].accountName,
          apiKey: acc.hasApiKey ? acc.maskedApiKey || '******' : '',
          secretKey: acc.hasSecretKey ? acc.maskedSecretKey || '******' : '',
          passphrase: acc.hasPassphrase ? '******' : '',
          isTestnet: acc.isTestnet ?? 0,
          hasApiKey: !!acc.hasApiKey,
          hasSecretKey: !!acc.hasSecretKey,
          hasPassphrase: !!acc.hasPassphrase,
          balanceUsdt: acc.balanceUsdt ?? 0,
          availableBalanceUsdt: acc.availableBalanceUsdt ?? 0,
          status: acc.status || 'INACTIVE',
          isActive: !!acc.isActive,
        };
      }

      const activeFromStrategy = (strategyRes?.data?.activeExchange || '').trim().toUpperCase();
      const activeFromList = accounts.find((a) => a.isActive && a.exchangeType !== 'PAPER')?.exchangeType?.toUpperCase() || '';
      const resolvedActive = activeFromStrategy || activeFromList;

      setExchangeConfigMap(nextMap);
      setAppliedActiveExchange(resolvedActive);
      if (resolvedActive) {
        setSelectedActiveExchange(resolvedActive);
      }

      const initialEdit = preferredEditId || resolvedActive || editingExchange || 'BINANCE';
      loadExchangeIntoForm(initialEdit, nextMap);
    } catch (e) {
      console.warn('获取交易所凭证配置失败:', e);
    }
  }

  // 注释：将指定交易所已保存的配置载入下方编辑表单
  // 时间：2026/11/25
  // 作者：郭翰林
  function loadExchangeIntoForm(exchangeId: string, map = exchangeConfigMap) {
    const meta = MAINSTREAM_EXCHANGES.find((e) => e.id === exchangeId) || MAINSTREAM_EXCHANGES[0];
    const existing = map[exchangeId];
    setEditingExchange(exchangeId);
    setFormAccountName(existing?.accountName || meta.defaultLabel);
    setFormApiKey(existing?.apiKey || '');
    setFormSecretKey(existing?.secretKey || '');
    setFormPassphrase(existing?.passphrase || '');
    setFormIsTestnet(existing?.isTestnet ?? 0);
  }

  // 注释：单选切换待接入的实盘交易所 (最多仅允许选中 1 家)
  // 时间：2026/11/25
  // 作者：郭翰林
  function handleSelectExchangeCard(exchangeId: string) {
    setSelectedActiveExchange(exchangeId);
    loadExchangeIntoForm(exchangeId);
  }

  // 注释：应用并启用唯一选中的实盘接入交易所
  // 时间：2026/11/25
  // 作者：郭翰林
  async function handleApplyActiveExchange() {
    const target = selectedActiveExchange;
    const conf = exchangeConfigMap[target];
    if (!conf?.hasApiKey) {
      await modal.warning(
        `请先在下方配置并保存【${target}】的 API Key 与 Secret Key，再启用接入！`,
        '尚未配置凭证'
      );
      loadExchangeIntoForm(target);
      return;
    }

    setApplyingActive(true);
    try {
      await NetWorkController.selectActiveExchange({ exchangeType: target });
      setAppliedActiveExchange(target);
      await loadExchangeSettings(editingExchange);
      await modal.success(
        `已切换唯一实盘接入交易所为【${target}】并热生效！其余已配置交易所凭证将作为热备保留。`,
        '实盘交易所已切换'
      );
      onRefresh();
    } catch (e: any) {
      await modal.error('切换实盘交易所失败: ' + (e?.message || '未知错误'), '切换异常');
    } finally {
      setApplyingActive(false);
    }
  }

  // 注释：保存当前编辑交易所的 API 凭证 (支持 3 家独立保存，已保存密钥自动掩码保护)
  // 时间：2026/11/25
  // 作者：郭翰林
  async function handleSaveExchange() {
    const target = editingExchange;
    const existing = exchangeConfigMap[target];
    const hasNewKey = formApiKey && !formApiKey.includes('***');
    const hasNewSecret = formSecretKey && !formSecretKey.includes('***');
    const hasNewPass = formPassphrase && !formPassphrase.includes('***');

    if (!existing?.hasApiKey && (!hasNewKey || !hasNewSecret)) {
      await modal.warning(`首次配置 ${target} 时，请完整填入 API Key 和 Secret Key！`, '校验提示');
      return;
    }
    if (target === 'OKX' && !existing?.hasPassphrase && !hasNewPass) {
      await modal.warning('OKX 必须填写 Passphrase 口令密码！', '校验提示');
      return;
    }

    setSaving(true);
    try {
      await NetWorkController.saveExchangeConfig({
        exchangeType: target,
        accountName: formAccountName.trim(),
        apiKey: hasNewKey ? formApiKey.trim() : undefined,
        secretKey: hasNewSecret ? formSecretKey.trim() : undefined,
        passphrase: target === 'OKX' && hasNewPass ? formPassphrase.trim() : undefined,
        isTestnet: formIsTestnet,
      });

      await loadExchangeSettings(target);
      await modal.success(
        `【${target}】API 凭证配置已 AES-256 加密保存并热生效！`,
        '保存成功'
      );
      onRefresh();
    } catch (e: any) {
      await modal.error('保存失败: ' + (e?.message || '未知错误'), '保存异常');
    } finally {
      setSaving(false);
    }
  }

  // 注释：执行当前编辑交易所的连通性握手测试，并同步拉取实时余额与用户信息
  // 时间：2026/11/25
  // 作者：郭翰林
  async function handleCheckExchangeHealth() {
    const target = editingExchange;
    setTestingConn(true);
    try {
      const res = await NetWorkController.checkExchangeConfig({
        exchangeType: target,
        apiKey: formApiKey,
        secretKey: formSecretKey,
        passphrase: target === 'OKX' ? formPassphrase : undefined,
        isTestnet: formIsTestnet,
      });
      if (res?.data) {
        setCheckResultMap((prev) => ({ ...prev, [target]: res.data }));
        if (res.data.accountInfo) {
          setAccountInfoMap((prev) => ({ ...prev, [target]: res.data.accountInfo || null }));
        }
      }
    } catch (e: any) {
      setCheckResultMap((prev) => ({
        ...prev,
        [target]: {
          available: false,
          exchangeType: target,
          environment: formIsTestnet === 1 ? 'TESTNET' : 'MAINNET',
          responseTimeMs: 0,
          message: e?.message || '连通性请求异常，请检查网络或后端服务',
          accountInfo: null,
        },
      }));
    } finally {
      setTestingConn(false);
    }
  }

  // 注释：单独实时查询当前交易所账户余额与用户信息
  // 时间：2026/11/25
  // 作者：郭翰林
  async function handleCheckAccountInfo() {
    const target = editingExchange;
    setQueryingInfo(true);
    try {
      const res = await NetWorkController.checkExchangeAccountInfo({
        exchangeType: target,
        apiKey: formApiKey,
        secretKey: formSecretKey,
        passphrase: target === 'OKX' ? formPassphrase : undefined,
        isTestnet: formIsTestnet,
      });
      if (res?.data) {
        setAccountInfoMap((prev) => ({ ...prev, [target]: res.data }));
      }
    } catch (e: any) {
      setAccountInfoMap((prev) => ({
        ...prev,
        [target]: {
          querySuccess: false,
          exchangeType: target,
          environment: formIsTestnet === 1 ? 'TESTNET' : 'MAINNET',
          message: e?.message || '账户信息查询异常，请检查网络或后端服务',
        },
      }));
    } finally {
      setQueryingInfo(false);
    }
  }

  // 注释：重置模拟仓资金
  // 时间：2026/11/25
  // 作者：郭翰林
  async function handleResetPaper() {
    const confirmed = await modal.confirm({
      title: '重置模拟仓确认',
      content: '确定要重置模拟仓资金为 10,000 USDT 吗？这将恢复初始本金并重新初始化状态。',
      type: 'warning',
      confirmText: '确认重置',
      cancelText: '取消',
    });
    if (!confirmed) return;
    try {
      await NetWorkController.resetPaperTrading({ amount: 10000.0 });
      await modal.success('模拟仓资金已成功重置为 10,000 USDT！', '重置成功');
      onRefresh();
    } catch (e: any) {
      await modal.error('重置失败: ' + (e?.message || '未知错误'), '重置异常');
    }
  }

  // 注释：渲染顶部唯一实盘交易所单选卡片区 (对齐大模型选用卡片)
  function renderActiveExchangeSelector() {
    const configuredCount = MAINSTREAM_EXCHANGES.filter((e) => exchangeConfigMap[e.id]?.hasApiKey).length;

    return (
      <div className="p-3.5 rounded-lg bg-gray-900/90 border border-yellow-900/40 space-y-2.5">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <span className="text-xs font-bold text-yellow-300 font-sans">
              实盘接入交易所选用 (单选 · 最多1家)
            </span>
            <span className="text-[10px] px-2 py-0.5 rounded-full bg-yellow-950 text-yellow-400 border border-yellow-800">
              已配置 {configuredCount}/3 · 当前接入: {appliedActiveExchange || '未指定'}
            </span>
          </div>
          <button
            type="button"
            onClick={handleApplyActiveExchange}
            disabled={applyingActive || saving}
            className="px-3 py-1 bg-yellow-500 hover:bg-yellow-400 text-black text-[11px] font-bold rounded shadow transition-all font-sans disabled:opacity-50"
          >
            {applyingActive ? '切换中...' : '应用接入此交易所'}
          </button>
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-3 gap-2">
          {MAINSTREAM_EXCHANGES.map((ex) => {
            const isSelected = selectedActiveExchange === ex.id;
            const isApplied = appliedActiveExchange === ex.id;
            const conf = exchangeConfigMap[ex.id];
            return (
              <button
                key={ex.id}
                type="button"
                onClick={() => handleSelectExchangeCard(ex.id)}
                className={`p-2.5 rounded border text-left text-xs transition-all relative ${
                  isSelected
                    ? 'bg-yellow-950/40 border-yellow-500 text-white'
                    : 'bg-gray-800/60 border-gray-700 text-gray-400 hover:text-gray-200'
                }`}
              >
                <div className="flex items-center justify-between font-bold font-sans">
                  <span>{ex.name}</span>
                  {isSelected && <Check className="w-3.5 h-3.5 text-yellow-400" />}
                </div>
                <div className="text-[10px] text-gray-400 truncate mt-0.5 font-sans">
                  {ex.tag}
                </div>
                <div className="flex flex-wrap items-center gap-1 mt-1.5">
                  {conf?.hasApiKey ? (
                    <span className="text-[9px] px-1.5 py-0.2 rounded bg-green-950 text-green-400 border border-green-800">
                      已配Key
                    </span>
                  ) : (
                    <span className="text-[9px] px-1.5 py-0.2 rounded bg-gray-900 text-gray-500 border border-gray-700">
                      未配置
                    </span>
                  )}
                  {conf?.hasApiKey && (
                    <span className="text-[9px] px-1.5 py-0.2 rounded bg-gray-900 text-gray-300 border border-gray-700">
                      {conf.isTestnet === 1 ? '测试网' : '主网'}
                    </span>
                  )}
                  {isApplied && (
                    <span className="text-[9px] px-1.5 py-0.2 rounded bg-yellow-900/60 text-yellow-300 border border-yellow-600 font-bold">
                      接入中
                    </span>
                  )}
                </div>
              </button>
            );
          })}
        </div>

        <div className="text-[11px] text-gray-400 bg-gray-950/60 p-2 rounded border border-gray-800 flex items-start gap-1.5 font-sans">
          <AlertCircle className="w-3.5 h-3.5 text-yellow-400 flex-shrink-0 mt-0.5" />
          <div>
            可同时配置并保存 <span className="text-gray-200 font-semibold">Binance / OKX / Bybit</span> 3 家主流交易所凭证，但实盘交易最终{' '}
            <span className="text-yellow-300 font-semibold">只能接入 1 家</span>。点击上方卡片并「应用接入此交易所」即可无损热切换。
          </div>
        </div>
      </div>
    );
  }

  // 注释：渲染 3 家交易所凭证快速切换列表
  function renderExchangeSwitchBar() {
    return (
      <div>
        <label className="block text-gray-300 mb-1.5 font-sans">
          选择要配置的交易所凭证 (3 家独立保存互不覆盖)
        </label>
        <div className="flex flex-wrap gap-1.5">
          {MAINSTREAM_EXCHANGES.map((ex) => {
            const isEditing = editingExchange === ex.id;
            const conf = exchangeConfigMap[ex.id];
            const testRes = checkResultMap[ex.id];

            return (
              <button
                key={ex.id}
                type="button"
                onClick={() => loadExchangeIntoForm(ex.id)}
                className={`px-3 py-1.5 rounded border text-xs font-sans transition-all flex items-center gap-1.5 ${
                  isEditing
                    ? 'bg-yellow-600/30 border-yellow-400 text-yellow-200 font-bold'
                    : 'bg-gray-800 border-gray-700 text-gray-400 hover:text-white'
                }`}
              >
                <Edit2 className="w-3 h-3" />
                <span>{ex.name}</span>
                {testRes ? (
                  testRes.available ? (
                    <span className="w-2 h-2 rounded-full bg-emerald-400 ring-2 ring-emerald-500/40" title="连通性测试通过" />
                  ) : (
                    <span className="w-2 h-2 rounded-full bg-rose-400 ring-2 ring-rose-500/40" title="连通性测试失败" />
                  )
                ) : conf?.hasApiKey ? (
                  <span className="w-1.5 h-1.5 rounded-full bg-green-400" title="已配置 API Key" />
                ) : null}
              </button>
            );
          })}
        </div>
      </div>
    );
  }

  // 注释：渲染实时账户余额与用户信息看板卡片 (对齐大模型额度看板)
  function renderAccountInfoCard(info: ExchangeAccountInfo) {
    if (!info.querySuccess) {
      return (
        <div className="p-3 rounded-lg bg-gray-950/80 border border-rose-800/60 flex items-start gap-2.5 text-xs font-sans text-rose-200">
          <AlertCircle className="w-4 h-4 text-rose-400 flex-shrink-0 mt-0.5" />
          <div className="flex-1 space-y-0.5">
            <div className="font-bold text-rose-300">账户信息查询未通过</div>
            <div className="text-[11px] leading-relaxed text-gray-300">{info.message || '请检查 API 凭证与网络配置'}</div>
          </div>
        </div>
      );
    }

    const totalEq = info.totalEquityUsdt ?? 0;
    const availBal = info.availableBalanceUsdt ?? 0;
    const walletBal = info.walletBalanceUsdt ?? 0;
    const upl = info.unrealizedPnlUsdt ?? 0;
    const isUplPositive = upl >= 0;

    return (
      <div className="p-3.5 rounded-lg bg-gray-950/85 border border-emerald-800/60 space-y-3 font-sans">
        <div className="flex flex-wrap items-center justify-between gap-2 border-b border-gray-800 pb-2">
          <div className="flex items-center gap-1.5">
            <Wallet className="w-4 h-4 text-emerald-400" />
            <span className="text-xs font-bold text-emerald-200">
              {info.exchangeType} 实时账户余额与用户信息看板
            </span>
            <span className={`text-[10px] px-2 py-0.5 rounded-full border font-mono font-bold ${
              info.environment === 'TESTNET'
                ? 'bg-amber-950 text-amber-300 border-amber-700'
                : 'bg-emerald-950 text-emerald-300 border-emerald-700'
            }`}>
              {info.environment === 'TESTNET' ? 'Testnet 测试网' : 'Mainnet 主网实盘'}
            </span>
            {info.vipLevel && (
              <span className="text-[10px] px-2 py-0.5 rounded-full bg-gray-900 text-cyan-300 border border-cyan-800 font-mono">
                {info.vipLevel}
              </span>
            )}
          </div>
          <span className="text-[10px] text-gray-400">实时同步</span>
        </div>

        {/* 资金余额指标网格 */}
        <div className="grid grid-cols-2 sm:grid-cols-4 gap-2">
          <div className="p-2 rounded bg-gray-900/90 border border-gray-800">
            <div className="text-[10px] text-gray-400">总权益 (Equity)</div>
            <div className="text-sm font-bold font-mono text-white mt-0.5">{totalEq.toFixed(2)} U</div>
          </div>
          <div className="p-2 rounded bg-gray-900/90 border border-gray-800">
            <div className="text-[10px] text-gray-400">可用保证金</div>
            <div className="text-sm font-bold font-mono text-emerald-400 mt-0.5">{availBal.toFixed(2)} U</div>
          </div>
          <div className="p-2 rounded bg-gray-900/90 border border-gray-800">
            <div className="text-[10px] text-gray-400">钱包余额</div>
            <div className="text-sm font-bold font-mono text-gray-200 mt-0.5">{walletBal.toFixed(2)} U</div>
          </div>
          <div className="p-2 rounded bg-gray-900/90 border border-gray-800">
            <div className="text-[10px] text-gray-400">未实现盈亏</div>
            <div className={`text-sm font-bold font-mono mt-0.5 ${isUplPositive ? 'text-emerald-400' : 'text-rose-400'}`}>
              {isUplPositive ? '+' : ''}{upl.toFixed(2)} U
            </div>
          </div>
        </div>

        {/* 用户账户详情网格 */}
        <div className="grid grid-cols-1 sm:grid-cols-2 gap-x-4 gap-y-1.5 text-[11px] bg-gray-900/60 p-2.5 rounded border border-gray-800/80">
          <div className="flex items-center justify-between gap-2">
            <span className="text-gray-400 flex items-center gap-1"><UserCheck className="w-3 h-3 text-cyan-400" /> 用户 UID:</span>
            <span className="font-mono text-gray-200 truncate">{info.uid || '-'}</span>
          </div>
          <div className="flex items-center justify-between gap-2">
            <span className="text-gray-400">账户备注:</span>
            <span className="text-gray-200 truncate">{info.accountLabel || '-'}</span>
          </div>
          <div className="flex items-center justify-between gap-2">
            <span className="text-gray-400">保证金模式:</span>
            <span className="text-gray-200 truncate">{info.accountMode || '-'}</span>
          </div>
          <div className="flex items-center justify-between gap-2">
            <span className="text-gray-400">持仓模式:</span>
            <span className="text-gray-200 truncate">{info.positionMode || '-'}</span>
          </div>
          <div className="flex items-center justify-between gap-2">
            <span className="text-gray-400 flex items-center gap-1"><Shield className="w-3 h-3 text-yellow-400" /> 交易权限:</span>
            <span className={info.canTrade ? 'text-emerald-400 font-semibold' : 'text-amber-400 font-semibold'}>
              {info.canTrade ? '支持合约交易' : '受限/只读'} ({info.permissions || '-'})
            </span>
          </div>
          <div className="flex items-center justify-between gap-2">
            <span className="text-gray-400">当前合约持仓:</span>
            <span className="font-mono text-gray-200">{info.openPositionsCount ?? 0} 个活动持仓</span>
          </div>
          <div className="flex items-center justify-between gap-2 sm:col-span-2 pt-1 border-t border-gray-800/70">
            <span className="text-gray-400 shrink-0">资产明细:</span>
            <span className="font-mono text-gray-300 truncate">{info.assetSummary || '-'}</span>
          </div>
        </div>
      </div>
    );
  }

  // 注释：渲染连通性握手测试结果卡片 (对齐大模型连通性结果卡片)
  function renderCheckResultCard(result: CheckExchangeResponse) {
    return (
      <div
        className={`p-3 rounded-lg border text-xs flex items-start gap-2.5 ${
          result.available
            ? 'bg-emerald-950/40 border-emerald-500/50 text-emerald-200'
            : 'bg-rose-950/40 border-rose-500/50 text-rose-200'
        }`}
      >
        {result.available ? (
          <CheckCircle2 className="w-4 h-4 text-emerald-400 flex-shrink-0 mt-0.5" />
        ) : (
          <AlertCircle className="w-4 h-4 text-rose-400 flex-shrink-0 mt-0.5" />
        )}
        <div className="flex-1 space-y-1">
          <div className="flex items-center justify-between font-bold font-sans">
            <span>{result.available ? '交易所 API 连通正常 (鉴权通过)' : '交易所 API 连通异常 / 鉴权未通过'}</span>
            {result.responseTimeMs > 0 && (
              <span className="text-[10px] font-mono text-gray-400">耗时: {result.responseTimeMs}ms</span>
            )}
          </div>
          <p className="text-[11px] text-gray-300 font-sans leading-relaxed">{result.message}</p>
          {result.endpointUrl && (
            <p className="text-[10px] text-gray-400 font-mono">探测端点: {result.endpointUrl}</p>
          )}
        </div>
      </div>
    );
  }

  // 注释：渲染当前正在编辑的交易所凭证表单
  function renderEditingExchangeForm() {
    const meta = MAINSTREAM_EXCHANGES.find((e) => e.id === editingExchange) || MAINSTREAM_EXCHANGES[0];
    const currentCheckResult = checkResultMap[editingExchange];
    const currentAccountInfo = accountInfoMap[editingExchange] || currentCheckResult?.accountInfo;

    return (
      <div className="p-4 rounded-lg bg-gray-900 border border-gray-800 space-y-3">
        <div className="flex items-center justify-between border-b border-gray-800 pb-2">
          <div className="flex items-center gap-2">
            <Key className="w-3.5 h-3.5 text-yellow-400" />
            <span className="text-xs font-bold text-white font-sans">配置 {meta.name}</span>
            <span className="text-[10px] text-yellow-400/80 font-sans">{meta.tag}</span>
          </div>
          <span className="text-[11px] text-gray-400 font-mono">ID: {meta.id}</span>
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
          <div>
            <label className="block text-gray-300 mb-1 font-sans text-xs">账户别名</label>
            <input
              type="text"
              value={formAccountName}
              onChange={(e) => setFormAccountName(e.target.value)}
              placeholder={meta.defaultLabel}
              className="w-full bg-gray-950 border border-gray-700 rounded p-2 text-white placeholder-gray-500 focus:outline-none focus:border-yellow-500 font-sans text-xs"
            />
          </div>

          <div className="flex items-end pb-1.5">
            <label className="flex items-center gap-2 text-gray-300 text-xs font-sans cursor-pointer select-none">
              <input
                type="checkbox"
                checked={formIsTestnet === 1}
                onChange={(e) => setFormIsTestnet(e.target.checked ? 1 : 0)}
                className="rounded accent-yellow-500"
              />
              <span>使用官方 Testnet / 模拟盘测试网环境</span>
            </label>
          </div>
        </div>

        <div>
          <label className="block text-gray-300 mb-1 font-sans text-xs">
            API Key (AES-256 加密存储，支持掩码留空热更新)
          </label>
          <input
            type="password"
            value={formApiKey}
            onChange={(e) => setFormApiKey(e.target.value)}
            placeholder="填入具备只读+合约交易权限的 API Key"
            className="w-full bg-gray-950 border border-gray-700 rounded p-2 text-white placeholder-gray-500 focus:outline-none focus:border-yellow-500 font-mono text-xs"
          />
        </div>

        <div>
          <label className="block text-gray-300 mb-1 font-sans text-xs">Secret Key</label>
          <input
            type="password"
            value={formSecretKey}
            onChange={(e) => setFormSecretKey(e.target.value)}
            placeholder="填入对应 Secret Key (AES-256 加密落库)"
            className="w-full bg-gray-950 border border-gray-700 rounded p-2 text-white placeholder-gray-500 focus:outline-none focus:border-yellow-500 font-mono text-xs"
          />
        </div>

        {editingExchange === 'OKX' && (
          <div>
            <label className="block text-gray-300 mb-1 font-sans text-xs">Passphrase (欧易专属口令密码)</label>
            <input
              type="password"
              value={formPassphrase}
              onChange={(e) => setFormPassphrase(e.target.value)}
              placeholder="创建 OKX API 时设置的 Passphrase"
              className="w-full bg-gray-950 border border-gray-700 rounded p-2 text-white placeholder-gray-500 focus:outline-none focus:border-yellow-500 font-mono text-xs"
            />
          </div>
        )}

        <p className="text-[10px] text-gray-500 font-sans">{meta.endpointHint}</p>

        {/* 1. 实时账户余额与用户信息看板 */}
        {currentAccountInfo && renderAccountInfoCard(currentAccountInfo)}

        {/* 2. 连通性测试结果卡片 */}
        {currentCheckResult && renderCheckResultCard(currentCheckResult)}

        <div className="flex flex-wrap items-center justify-between gap-2 pt-3 border-t border-gray-800">
          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              onClick={handleCheckAccountInfo}
              disabled={queryingInfo || testingConn || saving}
              className="flex items-center gap-1.5 px-3 py-1.5 bg-emerald-950/70 hover:bg-emerald-900 text-emerald-200 text-xs font-bold rounded font-sans border border-emerald-700/80 hover:border-emerald-500 shadow transition-all disabled:opacity-50"
            >
              {queryingInfo ? (
                <RefreshCw className="w-3.5 h-3.5 animate-spin text-emerald-400" />
              ) : (
                <Sparkles className="w-3.5 h-3.5 text-emerald-400" />
              )}
              {queryingInfo ? '查询中...' : '⚡ 查询余额与用户信息'}
            </button>

            <button
              type="button"
              onClick={handleCheckExchangeHealth}
              disabled={testingConn || queryingInfo || saving}
              className="flex items-center gap-1.5 px-3 py-1.5 bg-gray-800 hover:bg-gray-700 text-gray-200 text-xs font-bold rounded font-sans border border-gray-700 hover:border-gray-600 shadow transition-all disabled:opacity-50"
            >
              {testingConn ? (
                <RefreshCw className="w-3.5 h-3.5 animate-spin text-cyan-400" />
              ) : (
                <Activity className="w-3.5 h-3.5 text-cyan-400" />
              )}
              {testingConn ? '连通测试中...' : '测试交易所连通性'}
            </button>

            <button
              type="button"
              onClick={handleResetPaper}
              className="flex items-center gap-1.5 px-2.5 py-1.5 bg-gray-800/80 hover:bg-gray-700 text-gray-300 text-xs rounded border border-gray-700 font-sans"
              title="将高保真模拟盘资金重置为 10,000 USDT"
            >
              <RotateCcw className="w-3.5 h-3.5" />
              重置模拟仓
            </button>
          </div>

          <button
            type="button"
            onClick={handleSaveExchange}
            disabled={saving || testingConn || queryingInfo}
            className="flex items-center gap-1.5 px-4 py-1.5 bg-yellow-500 hover:bg-yellow-400 text-black text-xs font-bold rounded font-sans shadow disabled:opacity-50"
          >
            <Save className="w-3.5 h-3.5" />
            保存 {meta.name} 配置并热生效
          </button>
        </div>
      </div>
    );
  }

  return (
    <div className="space-y-4 text-xs font-mono">
      {renderActiveExchangeSelector()}
      {renderExchangeSwitchBar()}
      {renderEditingExchangeForm()}
    </div>
  );
}
