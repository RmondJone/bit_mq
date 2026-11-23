'use client';

import React, { useState, useEffect } from 'react';
import {
  X,
  Key,
  Cpu,
  RotateCcw,
  Save,
  ShieldCheck,
  Check,
  Edit2,
  AlertCircle,
  Activity,
  Sparkles,
  Clock,
  Calendar,
  CheckCircle2,
  RefreshCw,
} from 'lucide-react';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import type { CheckLlmResponse, CodePlanQuotaInfo } from '@/lib/modules/quant/models/response/checkLlm.response';
import { useModal } from '@/components/common/ModalContext';

interface Props {
  isOpen: boolean;
  onClose: () => void;
  onRefresh: () => void;
}

interface ProviderMeta {
  id: string;
  name: string;
  tag: string;
  defaultBaseUrl: string;
  defaultModel: string;
  recommendedModels: string[];
}

const LLM_PROVIDERS: ProviderMeta[] = [
  {
    id: 'GLM',
    name: '智谱 GLM',
    tag: 'GLM Coding Plan / Anthropic Messages 协议',
    defaultBaseUrl: 'https://open.bigmodel.cn/api/anthropic',
    defaultModel: 'glm-5.3',
    recommendedModels: ['glm-5.3', 'glm-4-flash', 'glm-4-plus'],
  },
  {
    id: 'CLAUDE',
    name: 'Anthropic Claude',
    tag: 'Anthropic 官方原生协议',
    defaultBaseUrl: 'https://api.anthropic.com',
    defaultModel: 'claude-3-5-sonnet-20241022',
    recommendedModels: ['claude-3-7-sonnet-20250219', 'claude-3-5-sonnet-20241022', 'claude-3-5-haiku-20241022'],
  },
  {
    id: 'DEEPSEEK',
    name: 'DeepSeek',
    tag: '官方 Anthropic 兼容端点 / 深度推理',
    defaultBaseUrl: 'https://api.deepseek.com/anthropic',
    defaultModel: 'deepseek-chat',
    recommendedModels: ['deepseek-chat', 'deepseek-reasoner'],
  },
  {
    id: 'KIMI',
    name: 'Moonshot Kimi',
    tag: 'Moonshot 官方 Anthropic 兼容端点',
    defaultBaseUrl: 'https://api.moonshot.cn/anthropic',
    defaultModel: 'kimi-k3.1-pro',
    recommendedModels: ['kimi-k3.1-pro', 'moonshot-v1-8k', 'moonshot-v1-32k'],
  },
  {
    id: 'MINIMAX',
    name: 'Minimax (名之梦)',
    tag: 'MiniMax 官方 Anthropic 兼容端点',
    defaultBaseUrl: 'https://api.minimax.cn/anthropic',
    defaultModel: 'MiniMax-M3',
    recommendedModels: ['MiniMax-M3', 'MiniMax-M3.1-Flash', 'MiniMax-Text-01'],
  },
  {
    id: 'OPENAI',
    name: 'OpenAI / 聚合中转',
    tag: '中转聚合站 Anthropic 兼容协议',
    defaultBaseUrl: 'https://api.tokenplus.cn',
    defaultModel: 'gpt-4o',
    recommendedModels: ['gpt-4o', 'gpt-4o-mini', 'claude-3-5-sonnet-20241022'],
  },
  {
    id: 'GEMINI',
    name: 'Google Gemini',
    tag: '超大窗口 / 多模态感知',
    defaultBaseUrl: 'https://generativelanguage.googleapis.com',
    defaultModel: 'gemini-1.5-pro',
    recommendedModels: ['gemini-1.5-pro', 'gemini-1.5-flash', 'gemini-2.0-flash'],
  },
];

// 注释：系统运行时动态配置与交易所/大模型密钥管理弹窗
// 时间：2026/11/21
// 作者：BitQuant
export function SystemSettingsModal({ isOpen, onClose, onRefresh }: Props) {
  const modal = useModal();
  const [activeTab, setActiveTab] = useState<'EXCHANGE' | 'LLM'>('EXCHANGE');
  const [exchangeType, setExchangeType] = useState('BINANCE');
  const [apiKey, setApiKey] = useState('');
  const [secretKey, setSecretKey] = useState('');
  const [passphrase, setPassphrase] = useState('');
  const [isTestnet, setIsTestnet] = useState(0);

  // 策略当前启用的 LLM 列表 (最多2个，用于交叉验证)
  const [selectedStrategyProviders, setSelectedStrategyProviders] = useState<string[]>(['DEEPSEEK']);

  // 当前正在配置/编辑的大模型厂商
  const [editingProvider, setEditingProvider] = useState<string>('DEEPSEEK');
  const [llmFormKey, setLlmFormKey] = useState('');
  const [llmFormModel, setLlmFormModel] = useState('');
  const [llmFormBaseUrl, setLlmFormBaseUrl] = useState('');

  // 存储所有已配置的模型键值状态映射
  const [providerConfigMap, setProviderConfigMap] = useState<Record<string, { key: string; model: string; baseUrl: string; hasKey: boolean }>>({});

  const [saving, setSaving] = useState(false);
  const [testingLlm, setTestingLlm] = useState(false);
  const [checkingQuota, setCheckingQuota] = useState(false);
  const [testResultMap, setTestResultMap] = useState<Record<string, CheckLlmResponse | null>>({});
  const [quotaResultMap, setQuotaResultMap] = useState<Record<string, CodePlanQuotaInfo | null>>({});

  useEffect(() => {
    if (isOpen) {
      loadSettings();
    }
  }, [isOpen]);

  // 注释：加载配置并回显
  async function loadSettings() {
    try {
      const [cfgRes, strategyRes] = await Promise.all([
        NetWorkController.getSystemConfigs(),
        NetWorkController.getStrategyStatus(),
      ]);

      const map: Record<string, { key: string; model: string; baseUrl: string; hasKey: boolean }> = {};
      LLM_PROVIDERS.forEach(function initProvider(p) {
        map[p.id] = {
          key: '',
          model: p.defaultModel,
          baseUrl: p.defaultBaseUrl,
          hasKey: false,
        };
      });

      if (cfgRes?.data?.list) {
        for (const item of cfgRes.data.list) {
          for (const p of LLM_PROVIDERS) {
            if (item.configKey === `${p.id}_API_KEY`) {
              map[p.id].key = item.configValue || '';
              map[p.id].hasKey = !!(item.configValue && item.configValue.trim().length > 0);
            }
            if (item.configKey === `${p.id}_MODEL_NAME` && item.configValue) {
              map[p.id].model = item.configValue;
            }
            if (item.configKey === `${p.id}_BASE_URL` && item.configValue) {
              map[p.id].baseUrl = item.configValue;
            }
          }
        }
      }

      setProviderConfigMap(map);

      // 回显策略选用的模型
      if (strategyRes?.data?.llmProvider) {
        const parts = strategyRes.data.llmProvider.split(',').map((s) => s.trim().toUpperCase()).filter(Boolean);
        if (parts.length > 0) {
          setSelectedStrategyProviders(parts.slice(0, 2));
        }
      }

      // 默认载入第一个厂商的配置到表单
      loadProviderIntoForm('DEEPSEEK', map);
    } catch (e) {
      console.warn('获取系统配置失败:', e);
    }
  }

  // 注释：载入厂商到编辑表单
  function loadProviderIntoForm(providerId: string, map = providerConfigMap) {
    const meta = LLM_PROVIDERS.find((p) => p.id === providerId);
    const existing = map[providerId];
    setEditingProvider(providerId);
    setLlmFormKey(existing?.key || '');
    setLlmFormModel(existing?.model || meta?.defaultModel || '');
    setLlmFormBaseUrl(existing?.baseUrl || meta?.defaultBaseUrl || '');
  }

  // 注释：保存交易所凭证配置
  // 时间：2026/11/23
  // 作者：郭翰林
  async function handleSaveExchange() {
    setSaving(true);
    try {
      await NetWorkController.saveExchangeConfig({
        exchangeType,
        apiKey,
        secretKey,
        passphrase: exchangeType === 'OKX' ? passphrase : '',
        isTestnet,
      });
      await modal.success(`${exchangeType} 凭证配置已加密保存并热生效！`, '保存成功');
      setApiKey('');
      setSecretKey('');
      setPassphrase('');
      onRefresh();
    } catch (e: any) {
      await modal.error('保存失败: ' + (e?.message || '未知错误'), '保存异常');
    } finally {
      setSaving(false);
    }
  }

  // 注释：重置模拟仓
  // 时间：2026/11/23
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

  // 注释：保存单个大模型配置 (Key, Model, BaseUrl)
  // 时间：2026/11/23
  // 作者：郭翰林
  async function handleSaveCurrentLlmConfig() {
    setSaving(true);
    try {
      const p = editingProvider;
      // 1. 保存 API Key (密文)
      if (llmFormKey && !llmFormKey.includes('***')) {
        await NetWorkController.saveSystemConfig({
          configKey: `${p}_API_KEY`,
          configGroup: 'LLM',
          configValue: llmFormKey.trim(),
          isEncrypted: 1,
          description: `${p} API Key`,
        });
      }
      // 2. 保存选用模型名称 (自动去除客户端 [1m] 等标记)
      const cleanModel = (llmFormModel || '').replace(/\[.*?\]/g, '').trim();
      if (cleanModel) {
        await NetWorkController.saveSystemConfig({
          configKey: `${p}_MODEL_NAME`,
          configGroup: 'LLM',
          configValue: cleanModel,
          isEncrypted: 0,
          description: `${p} 选用模型`,
        });
        setLlmFormModel(cleanModel);
      }
      // 3. 保存 Base URL
      if (llmFormBaseUrl) {
        await NetWorkController.saveSystemConfig({
          configKey: `${p}_BASE_URL`,
          configGroup: 'LLM',
          configValue: llmFormBaseUrl.trim(),
          isEncrypted: 0,
          description: `${p} API 基础地址`,
        });
      }

      // 更新前端状态映射
      setProviderConfigMap((prev) => ({
        ...prev,
        [p]: {
          key: llmFormKey,
          model: llmFormModel,
          baseUrl: llmFormBaseUrl,
          hasKey: !!llmFormKey,
        },
      }));

      await modal.success(`【${p}】配置已成功保存并热生效！`, '模型配置已更新');
      onRefresh();
    } catch (e: any) {
      await modal.error('保存大模型配置失败: ' + (e?.message || '未知错误'), '配置异常');
    } finally {
      setSaving(false);
    }
  }

  // 注释：处理大模型可用性及 Code Plan 套餐额度检测
  // 时间：2026/11/23
  // 作者：BitQuant
  async function handleCheckLlmHealth() {
    const p = editingProvider;
    setTestingLlm(true);
    try {
      const res = await NetWorkController.checkLlmConfig({
        provider: p,
        apiKey: llmFormKey,
        modelName: llmFormModel,
        baseUrl: llmFormBaseUrl,
      });
      if (res?.data) {
        setTestResultMap((prev) => ({
          ...prev,
          [p]: res.data,
        }));
        if (res.data.codePlanInfo) {
          setQuotaResultMap((prev) => ({
            ...prev,
            [p]: res.data.codePlanInfo || null,
          }));
        }
      }
    } catch (e: any) {
      setTestResultMap((prev) => ({
        ...prev,
        [p]: {
          available: false,
          provider: p,
          modelName: llmFormModel,
          baseUrl: llmFormBaseUrl,
          responseTimeMs: 0,
          message: e?.message || '请求检测失败，请检查网络或后端服务',
          isCodePlan: false,
          codePlanInfo: null,
        },
      }));
    } finally {
      setTestingLlm(false);
    }
  }

  // 注释：单独查询当前大模型额度与配额使用情况
  // 时间：2026/11/23
  // 作者：BitQuant
  async function handleCheckQuota() {
    const p = editingProvider;
    setCheckingQuota(true);
    try {
      const res = await NetWorkController.checkLlmQuota({
        provider: p,
        apiKey: llmFormKey,
        modelName: llmFormModel,
        baseUrl: llmFormBaseUrl,
      });
      if (res?.data) {
        setQuotaResultMap((prev) => ({
          ...prev,
          [p]: res.data,
        }));
      }
    } catch (e: any) {
      setQuotaResultMap((prev) => ({
        ...prev,
        [p]: {
          planLevel: '查询失败',
          quotaType: 'UNSUPPORTED',
          querySuccess: false,
          message: e?.message || '额度查询请求异常，请检查网络或后端服务',
          fiveHourPercentage: 0,
          weeklyPercentage: 0,
        },
      }));
    } finally {
      setCheckingQuota(false);
    }
  }

  // 注释：切换勾选策略决策使用的模型 (最多2个)
  // 时间：2026/11/23
  // 作者：郭翰林
  function handleToggleStrategyProvider(pId: string) {
    if (selectedStrategyProviders.includes(pId)) {
      if (selectedStrategyProviders.length === 1) {
        modal.warning('策略必须至少保留 1 个大模型作为量化大脑！', '校验提示');
        return;
      }
      setSelectedStrategyProviders((prev) => prev.filter((id) => id !== pId));
    } else {
      if (selectedStrategyProviders.length >= 2) {
        modal.warning('策略决策模型最多选择 2 个！将启用双模型交叉验证。', '校验提示');
        return;
      }
      setSelectedStrategyProviders((prev) => [...prev, pId]);
    }
  }

  // 注释：应用并保存策略选用的模型组合
  // 时间：2026/11/23
  // 作者：郭翰林
  async function handleApplyStrategyProviders() {
    if (selectedStrategyProviders.length === 0) {
      await modal.warning('请至少选择 1 个大模型！', '校验提示');
      return;
    }
    setSaving(true);
    try {
      const providerStr = selectedStrategyProviders.join(',');
      await NetWorkController.updateStrategyConfig({ llmProvider: providerStr });
      await modal.success(`策略决策模型已设定为: [${providerStr}]，已热更新生效！`, '配置已生效');
      onRefresh();
    } catch (e: any) {
      await modal.error('应用策略模型配置失败: ' + (e?.message || '未知错误'), '应用异常');
    } finally {
      setSaving(false);
    }
  }

  // 注释：渲染交易所配置表单
  function renderExchangeTab() {
    return (
      <div className="space-y-4 text-xs font-mono">
        <div>
          <label className="block text-gray-300 mb-1 font-sans">选择交易所</label>
          <div className="flex gap-2">
            {['BINANCE', 'OKX', 'BYBIT'].map((type) => (
              <button
                key={type}
                onClick={() => setExchangeType(type)}
                className={`flex-1 py-2 rounded border font-bold transition-all ${exchangeType === type ? 'bg-yellow-500/20 border-yellow-500 text-yellow-400' : 'bg-gray-800 border-gray-700 text-gray-400'}`}
              >
                {type}
              </button>
            ))}
          </div>
        </div>

        <div>
          <label className="block text-gray-300 mb-1 font-sans">API Key</label>
          <input
            type="password"
            value={apiKey}
            onChange={(e) => setApiKey(e.target.value)}
            placeholder="填入交易所只读+期货交易权限的 API Key"
            className="w-full bg-gray-900 border border-gray-700 rounded p-2 text-white placeholder-gray-500 focus:outline-none focus:border-yellow-500"
          />
        </div>

        <div>
          <label className="block text-gray-300 mb-1 font-sans">Secret Key</label>
          <input
            type="password"
            value={secretKey}
            onChange={(e) => setSecretKey(e.target.value)}
            placeholder="填入对应 Secret Key (AES-256 加密落库)"
            className="w-full bg-gray-900 border border-gray-700 rounded p-2 text-white placeholder-gray-500 focus:outline-none focus:border-yellow-500"
          />
        </div>

        {exchangeType === 'OKX' && (
          <div>
            <label className="block text-gray-300 mb-1 font-sans">Passphrase (欧易专属口令密码)</label>
            <input
              type="password"
              value={passphrase}
              onChange={(e) => setPassphrase(e.target.value)}
              placeholder="创建 OKX API 时设置的 Passphrase"
              className="w-full bg-gray-900 border border-gray-700 rounded p-2 text-white placeholder-gray-500 focus:outline-none focus:border-yellow-500"
            />
          </div>
        )}

        <div className="flex items-center gap-2 pt-1 font-sans">
          <input
            type="checkbox"
            id="testnetCheck"
            checked={isTestnet === 1}
            onChange={(e) => setIsTestnet(e.target.checked ? 1 : 0)}
            className="rounded"
          />
          <label htmlFor="testnetCheck" className="text-gray-300 text-xs">使用该交易所官方 Testnet 测试网环境</label>
        </div>

        <div className="flex items-center justify-between pt-4 border-t border-gray-800">
          <button
            onClick={handleResetPaper}
            className="flex items-center gap-1.5 px-3 py-1.5 bg-gray-800 hover:bg-gray-700 text-gray-300 text-xs rounded border border-gray-700 font-sans"
          >
            <RotateCcw className="w-3.5 h-3.5" />
            重置模拟仓资金 (10,000 USDT)
          </button>

          <button
            onClick={handleSaveExchange}
            disabled={saving}
            className="flex items-center gap-1.5 px-4 py-1.5 bg-yellow-500 hover:bg-yellow-400 text-black text-xs font-bold rounded font-sans shadow"
          >
            <Save className="w-3.5 h-3.5" />
            保存 {exchangeType} 凭证并热生效
          </button>
        </div>
      </div>
    );
  }

  // 注释：渲染策略决策模型选用卡片 (最多选2个交叉验证)
  function renderStrategyModelSelector() {
    const isDual = selectedStrategyProviders.length === 2;
    return (
      <div className="p-3.5 rounded-lg bg-gray-900/90 border border-purple-900/40 space-y-2.5">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2">
            <span className="text-xs font-bold text-purple-300">策略决策大脑 LLM 选用 (最多2个)</span>
            <span className="text-[10px] px-2 py-0.5 rounded-full bg-purple-950 text-purple-400 border border-purple-800">
              已选 {selectedStrategyProviders.length}/2
            </span>
          </div>
          <button
            onClick={handleApplyStrategyProviders}
            disabled={saving}
            className="px-3 py-1 bg-purple-600 hover:bg-purple-500 text-white text-[11px] font-bold rounded shadow transition-all"
          >
            应用此模型组合
          </button>
        </div>

        <div className="grid grid-cols-2 sm:grid-cols-4 gap-2">
          {LLM_PROVIDERS.map((p) => {
            const isSelected = selectedStrategyProviders.includes(p.id);
            const conf = providerConfigMap[p.id];
            return (
              <button
                key={p.id}
                onClick={() => handleToggleStrategyProvider(p.id)}
                className={`p-2 rounded border text-left text-xs transition-all relative ${
                  isSelected
                    ? 'bg-purple-950/60 border-purple-500 text-white'
                    : 'bg-gray-800/60 border-gray-700 text-gray-400 hover:text-gray-200'
                }`}
              >
                <div className="flex items-center justify-between font-bold">
                  <span>{p.name}</span>
                  {isSelected && <Check className="w-3.5 h-3.5 text-purple-400" />}
                </div>
                <div className="text-[10px] text-gray-400 truncate mt-0.5 font-mono">
                  {conf?.model || p.defaultModel}
                </div>
                {conf?.hasKey && (
                  <span className="inline-block mt-1 text-[9px] px-1 py-0.2 rounded bg-green-950 text-green-400 border border-green-800">
                    已配Key
                  </span>
                )}
              </button>
            );
          })}
        </div>

        <div className="text-[11px] text-gray-400 bg-gray-950/60 p-2 rounded border border-gray-800 flex items-start gap-1.5">
          <AlertCircle className="w-3.5 h-3.5 text-purple-400 flex-shrink-0 mt-0.5" />
          <div>
            {isDual ? (
              <span className="text-purple-300 font-medium">
                已启用【双LLM交叉验证模式】：由 {selectedStrategyProviders.join(' + ')} 独立推演，方向完全一致且置信度均在 80% 以上才执行开仓，极致杜绝幻觉！
              </span>
            ) : (
              <span className="text-gray-300">
                当前为【单模型决策模式】({selectedStrategyProviders[0] || '无'})：必须达到 80% 以上高置信度红线门禁才允许执行仓位操作。
              </span>
            )}
          </div>
        </div>
      </div>
    );
  }

  // 注释：渲染 Code Plan 套餐 5小时与周额度监控卡片 (兼顾余额模式)
  // 时间：2026/11/23
  // 作者：BitQuant
  function renderCodePlanQuotaCard(info: CodePlanQuotaInfo) {
    if (info.quotaType === 'BALANCE' || info.balanceInfo) {
      return (
        <div className="p-3.5 rounded-lg bg-gray-950/80 border border-emerald-800/60 space-y-2 font-sans">
          <div className="flex items-center justify-between border-b border-gray-800 pb-2">
            <div className="flex items-center gap-1.5">
              <Sparkles className="w-4 h-4 text-emerald-400" />
              <span className="text-xs font-bold text-emerald-200">
                账户额度与资金余额看板
              </span>
              <span className="text-[10px] px-2 py-0.5 rounded-full bg-emerald-950 text-emerald-400 border border-emerald-700 font-mono font-bold">
                {info.planLevel || '按量计费'}
              </span>
            </div>
            <span className="text-[10px] text-gray-400">实时账户余额</span>
          </div>
          <div className="p-2.5 rounded bg-gray-900/90 border border-gray-800 flex items-center justify-between">
            <span className="text-xs text-gray-300">当前可用总余额</span>
            <span className="text-sm font-bold font-mono text-emerald-400">
              {info.balanceInfo || '正常'}
            </span>
          </div>
        </div>
      );
    }

    if (info.querySuccess === false) {
      return (
        <div className="p-3 rounded-lg bg-gray-950/80 border border-gray-800 flex items-start gap-2.5 text-xs font-sans text-gray-400">
          <AlertCircle className="w-4 h-4 text-gray-400 flex-shrink-0 mt-0.5" />
          <div className="flex-1 space-y-0.5">
            <div className="font-bold text-gray-300">配额查询提示</div>
            <div className="text-[11px] leading-relaxed text-gray-400">
              {info.message || '当前厂商暂未开放公网配额查询端点，或该 Key 未开通 Coding Plan 专属订阅'}
            </div>
          </div>
        </div>
      );
    }

    const fivePct = Math.min(100, Math.max(0, info.fiveHourPercentage || 0));
    const weekPct = Math.min(100, Math.max(0, info.weeklyPercentage || 0));
    const fiveRemain = Math.max(0, 100 - fivePct);
    const weekRemain = Math.max(0, 100 - weekPct);

    function getBarColor(pct: number) {
      if (pct >= 90) return 'bg-rose-500';
      if (pct >= 70) return 'bg-amber-400';
      return 'bg-emerald-400';
    }

    function getTextColor(pct: number) {
      if (pct >= 90) return 'text-rose-400';
      if (pct >= 70) return 'text-amber-300';
      return 'text-emerald-300';
    }

    return (
      <div className="p-3.5 rounded-lg bg-gray-950/80 border border-purple-800/50 space-y-3 font-sans">
        <div className="flex items-center justify-between border-b border-gray-800 pb-2">
          <div className="flex items-center gap-1.5">
            <Sparkles className="w-4 h-4 text-purple-400" />
            <span className="text-xs font-bold text-purple-200">
              Code Plan 专属订阅额度看板
            </span>
            {info.planLevel && (
              <span className="text-[10px] px-2 py-0.5 rounded-full bg-purple-900/60 text-purple-300 border border-purple-600 font-mono font-bold">
                {info.planLevel}
              </span>
            )}
          </div>
          <span className="text-[10px] text-gray-400">双层周期滚动限额已同步</span>
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
          {/* 5小时滚动额度 */}
          <div className="p-2.5 rounded bg-gray-900/90 border border-gray-800 space-y-1.5">
            <div className="flex items-center justify-between text-xs">
              <span className="text-gray-300 flex items-center gap-1 font-sans">
                <Clock className="w-3.5 h-3.5 text-cyan-400" />
                5 小时滚动额度
              </span>
              <span className={`font-mono font-bold ${getTextColor(fivePct)}`}>
                已用 {fivePct.toFixed(1)}% (余 {fiveRemain.toFixed(1)}%)
              </span>
            </div>

            <div className="w-full bg-gray-950 h-2 rounded-full overflow-hidden border border-gray-800">
              <div
                className={`h-full rounded-full transition-all duration-500 ${getBarColor(fivePct)}`}
                style={{ width: `${fivePct}%` }}
              />
            </div>

            <div className="flex items-center justify-between text-[10px] text-gray-400 font-mono pt-0.5">
              <span>已用: {fivePct.toFixed(1)}%</span>
              <span>刷新倒计时: {info.fiveHourResetCountdown || '—'}</span>
            </div>
          </div>

          {/* 周额度 */}
          <div className="p-2.5 rounded bg-gray-900/90 border border-gray-800 space-y-1.5">
            <div className="flex items-center justify-between text-xs">
              <span className="text-gray-300 flex items-center gap-1 font-sans">
                <Calendar className="w-3.5 h-3.5 text-indigo-400" />
                每周累计限额
              </span>
              <span className={`font-mono font-bold ${getTextColor(weekPct)}`}>
                已用 {weekPct.toFixed(1)}% (余 {weekRemain.toFixed(1)}%)
              </span>
            </div>

            <div className="w-full bg-gray-950 h-2 rounded-full overflow-hidden border border-gray-800">
              <div
                className={`h-full rounded-full transition-all duration-500 ${getBarColor(weekPct)}`}
                style={{ width: `${weekPct}%` }}
              />
            </div>

            <div className="flex items-center justify-between text-[10px] text-gray-400 font-mono pt-0.5">
              <span>已用: {weekPct.toFixed(1)}%</span>
              <span>重置倒计时: {info.weeklyResetCountdown || '—'}</span>
            </div>
          </div>
        </div>
      </div>
    );
  }

  // 注释：渲染检测结果卡片
  // 时间：2026/11/23
  // 作者：BitQuant
  function renderLlmCheckResult(result: CheckLlmResponse) {
    return (
      <div className="space-y-2.5">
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
            <div className="flex items-center justify-between font-bold">
              <span>
                {result.available ? '大模型连通正常 (可用)' : '大模型连通异常 / 暂不可用'}
              </span>
              {result.responseTimeMs > 0 && (
                <span className="text-[10px] font-mono text-gray-400">
                  耗时: {result.responseTimeMs}ms
                </span>
              )}
            </div>
            <p className="text-[11px] text-gray-300 font-sans leading-relaxed">
              {result.message}
            </p>
          </div>
        </div>
      </div>
    );
  }

  // 注释：渲染当前编辑厂商的输入表单
  function renderEditingProviderForm() {
    const meta = LLM_PROVIDERS.find((p) => p.id === editingProvider) || LLM_PROVIDERS[0];
    const currentCheckResult = testResultMap[editingProvider];
    const currentQuotaInfo = quotaResultMap[editingProvider] || currentCheckResult?.codePlanInfo;

    return (
      <div className="p-4 rounded-lg bg-gray-900 border border-gray-800 space-y-3">
        <div className="flex items-center justify-between border-b border-gray-800 pb-2">
          <div className="flex items-center gap-2">
            <span className="text-xs font-bold text-white">配置 {meta.name}</span>
            <span className="text-[10px] text-purple-400 font-sans">{meta.tag}</span>
          </div>
          <span className="text-[11px] text-gray-400 font-mono">ID: {meta.id}</span>
        </div>

        <div>
          <label className="block text-gray-300 mb-1 font-sans text-xs">
            {meta.name} API Key (加密存储，热更新)
          </label>
          <input
            type="password"
            value={llmFormKey}
            onChange={(e) => setLlmFormKey(e.target.value)}
            placeholder="sk-..."
            className="w-full bg-gray-950 border border-gray-700 rounded p-2 text-white placeholder-gray-500 focus:outline-none focus:border-purple-500 font-mono text-xs"
          />
        </div>

        <div>
          <div className="flex items-center justify-between mb-1">
            <label className="text-gray-300 font-sans text-xs">选用模型 (Model Name)</label>
            <span className="text-[10px] text-gray-400">点击下方推荐模型或手动输入</span>
          </div>
          <div className="flex flex-wrap gap-1.5 mb-1.5">
            {meta.recommendedModels.map((m) => (
              <button
                key={m}
                type="button"
                onClick={() => setLlmFormModel(m)}
                className={`px-2 py-0.5 rounded text-[10px] font-mono border transition-all ${
                  llmFormModel === m
                    ? 'bg-purple-600 border-purple-400 text-white font-bold'
                    : 'bg-gray-800 border-gray-700 text-gray-400 hover:text-white'
                }`}
              >
                {m}
              </button>
            ))}
          </div>
          <input
            type="text"
            value={llmFormModel}
            onChange={(e) => setLlmFormModel(e.target.value)}
            placeholder={meta.defaultModel}
            className="w-full bg-gray-950 border border-gray-700 rounded p-2 text-white placeholder-gray-500 focus:outline-none focus:border-purple-500 font-mono text-xs"
          />
          <p className="text-[10px] text-gray-400 mt-1 font-sans">
            说明：请填写真实模型名（如 MiniMax-M3、glm-5.3）。若输入带有 [1m] 等客户端上下文窗口标记，系统在请求时会自动智能剥离清洗。
          </p>
        </div>

        <div>
          <div className="flex items-center justify-between mb-1">
            <label className="text-gray-300 font-sans text-xs">
              API 基础地址 (Base URL - 统一走 Anthropic Messages 协议)
            </label>
            <button
              type="button"
              onClick={() => setLlmFormBaseUrl(meta.defaultBaseUrl)}
              className="text-[10px] text-purple-400 hover:text-purple-300 underline font-sans"
            >
              填入预设地址
            </button>
          </div>
          <input
            type="text"
            value={llmFormBaseUrl}
            onChange={(e) => setLlmFormBaseUrl(e.target.value)}
            placeholder={meta.defaultBaseUrl}
            className="w-full bg-gray-950 border border-gray-700 rounded p-2 text-white placeholder-gray-500 focus:outline-none focus:border-purple-500 font-mono text-xs"
          />
          <p className="text-[10px] text-gray-500 mt-1 font-sans">
            注：将自动规范化补齐 /v1/messages 端点，如智谱 Coding Plan 端点为 https://open.bigmodel.cn/api/anthropic
          </p>
        </div>

        {/* 1. 大模型额度与配额监控看板 */}
        {currentQuotaInfo && renderCodePlanQuotaCard(currentQuotaInfo)}

        {/* 2. 连通性测试返回结果卡片 */}
        {currentCheckResult && renderLlmCheckResult(currentCheckResult)}

        <div className="flex flex-wrap items-center justify-between gap-2 pt-3 border-t border-gray-800">
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={handleCheckQuota}
              disabled={checkingQuota || testingLlm || saving}
              className="flex items-center gap-1.5 px-3 py-1.5 bg-purple-950/70 hover:bg-purple-900 text-purple-200 text-xs font-bold rounded font-sans border border-purple-700/80 hover:border-purple-500 shadow transition-all disabled:opacity-50"
            >
              {checkingQuota ? (
                <RefreshCw className="w-3.5 h-3.5 animate-spin text-purple-400" />
              ) : (
                <Sparkles className="w-3.5 h-3.5 text-purple-400" />
              )}
              {checkingQuota ? '正在查询额度...' : '⚡ 查询当前额度'}
            </button>

            <button
              type="button"
              onClick={handleCheckLlmHealth}
              disabled={testingLlm || checkingQuota || saving}
              className="flex items-center gap-1.5 px-3 py-1.5 bg-gray-800 hover:bg-gray-700 text-gray-200 text-xs font-bold rounded font-sans border border-gray-700 hover:border-gray-600 shadow transition-all disabled:opacity-50"
            >
              {testingLlm ? (
                <RefreshCw className="w-3.5 h-3.5 animate-spin text-cyan-400" />
              ) : (
                <Activity className="w-3.5 h-3.5 text-cyan-400" />
              )}
              {testingLlm ? '正在连通测试...' : '测试模型连通性'}
            </button>
          </div>

          <button
            onClick={handleSaveCurrentLlmConfig}
            disabled={saving || testingLlm || checkingQuota}
            className="flex items-center gap-1.5 px-4 py-1.5 bg-purple-600 hover:bg-purple-500 text-white text-xs font-bold rounded font-sans shadow"
          >
            <Save className="w-3.5 h-3.5" />
            保存 {meta.name} 配置并热生效
          </button>
        </div>
      </div>
    );
  }

  // 注释：渲染大模型多厂商选项卡
  function renderLlmTab() {
    return (
      <div className="space-y-4 text-xs font-mono">
        {/* 1. 策略选用模型卡片 (最多选2个) */}
        {renderStrategyModelSelector()}

        {/* 2. 厂商快速切换列表 */}
        <div>
          <label className="block text-gray-300 mb-1.5 font-sans">选择要配置的大模型厂商</label>
          <div className="flex flex-wrap gap-1.5">
            {LLM_PROVIDERS.map((p) => {
              const isEditing = editingProvider === p.id;
              const conf = providerConfigMap[p.id];
              const testRes = testResultMap[p.id];

              return (
                <button
                  key={p.id}
                  onClick={() => loadProviderIntoForm(p.id)}
                  className={`px-3 py-1.5 rounded border text-xs font-sans transition-all flex items-center gap-1.5 ${
                    isEditing
                      ? 'bg-purple-700 border-purple-400 text-white font-bold'
                      : 'bg-gray-800 border-gray-700 text-gray-400 hover:text-white'
                  }`}
                >
                  <Edit2 className="w-3 h-3" />
                  <span>{p.name}</span>
                  {testRes ? (
                    testRes.available ? (
                      testRes.isCodePlan ? (
                        <span className="w-2 h-2 rounded-full bg-purple-400 ring-2 ring-purple-500/40" title="Code Plan 可用" />
                      ) : (
                        <span className="w-2 h-2 rounded-full bg-emerald-400 ring-2 ring-emerald-500/40" title="握手正常可用" />
                      )
                    ) : (
                      <span className="w-2 h-2 rounded-full bg-rose-400 ring-2 ring-rose-500/40" title="连通异常不可用" />
                    )
                  ) : conf?.hasKey ? (
                    <span className="w-1.5 h-1.5 rounded-full bg-green-400" title="已配置 API Key" />
                  ) : null}
                </button>
              );
            })}
          </div>
        </div>

        {/* 3. 当前厂商配置表单 */}
        {renderEditingProviderForm()}
      </div>
    );
  }

  if (!isOpen) return null;

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/75 backdrop-blur-sm p-4">
      <div className="w-full max-w-2xl bg-crypto-card border border-crypto-border rounded-xl shadow-2xl overflow-hidden animate-in fade-in zoom-in-95 duration-150 max-h-[90vh] flex flex-col">
        <div className="flex items-center justify-between px-6 py-4 border-b border-crypto-border flex-shrink-0">
          <div className="flex items-center gap-2">
            <ShieldCheck className="w-5 h-5 text-crypto-green" />
            <h2 className="text-base font-bold text-white">系统运行时参数与模型密钥配置中心</h2>
          </div>
          <button onClick={onClose} className="text-gray-400 hover:text-white transition-all">
            <X className="w-5 h-5" />
          </button>
        </div>

        {/* 标签栏 */}
        <div className="flex border-b border-crypto-border bg-gray-900/60 text-xs flex-shrink-0">
          <button
            onClick={() => setActiveTab('EXCHANGE')}
            className={`flex-1 py-3 font-semibold flex items-center justify-center gap-2 border-b-2 transition-all ${
              activeTab === 'EXCHANGE'
                ? 'border-yellow-500 text-yellow-400 bg-crypto-card'
                : 'border-transparent text-gray-400 hover:text-gray-200'
            }`}
          >
            <Key className="w-4 h-4" />
            交易所 API Key 与模拟盘配置
          </button>
          <button
            onClick={() => setActiveTab('LLM')}
            className={`flex-1 py-3 font-semibold flex items-center justify-center gap-2 border-b-2 transition-all ${
              activeTab === 'LLM'
                ? 'border-purple-500 text-purple-400 bg-crypto-card'
                : 'border-transparent text-gray-400 hover:text-gray-200'
            }`}
          >
            <Cpu className="w-4 h-4" />
            大模型 Key / 选型 / 双LLM交叉验证
          </button>
        </div>

        <div className="p-6 overflow-y-auto flex-1">
          {activeTab === 'EXCHANGE' ? renderExchangeTab() : renderLlmTab()}
        </div>
      </div>
    </div>
  );
}
