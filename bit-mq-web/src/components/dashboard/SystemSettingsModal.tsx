'use client';

import React, { useState, useEffect } from 'react';
import { X, Key, Cpu, RotateCcw, Save, ShieldCheck, Check, Edit2, AlertCircle } from 'lucide-react';
import { NetWorkController } from '@/lib/axios/NetWorkController';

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
    id: 'DEEPSEEK',
    name: 'DeepSeek',
    tag: '性价比最高 / 深度推理',
    defaultBaseUrl: 'https://api.deepseek.com/v1',
    defaultModel: 'deepseek-chat',
    recommendedModels: ['deepseek-chat', 'deepseek-reasoner'],
  },
  {
    id: 'MINIMAX',
    name: 'Minimax (名之梦)',
    tag: '万亿 MoE / 高性能',
    defaultBaseUrl: 'https://api.minimax.chat/v1',
    defaultModel: 'MiniMax-Text-01',
    recommendedModels: ['MiniMax-Text-01', 'abab6.5s-chat', 'abab5.5-chat'],
  },
  {
    id: 'KIMI',
    name: 'Moonshot Kimi',
    tag: '长文本长上下文 / 细致洞察',
    defaultBaseUrl: 'https://api.moonshot.cn/v1',
    defaultModel: 'moonshot-v1-8k',
    recommendedModels: ['moonshot-v1-8k', 'moonshot-v1-32k', 'moonshot-v1-128k'],
  },
  {
    id: 'GLM',
    name: '智谱 GLM',
    tag: '数理逻辑强 / 毫秒级响应',
    defaultBaseUrl: 'https://open.bigmodel.cn/api/paas/v4',
    defaultModel: 'glm-4-flash',
    recommendedModels: ['glm-4-flash', 'glm-4', 'glm-4-plus', 'glm-4-air'],
  },
  {
    id: 'OPENAI',
    name: 'OpenAI GPT',
    tag: '行业标杆 / 综合稳健',
    defaultBaseUrl: 'https://api.openai.com/v1',
    defaultModel: 'gpt-4o',
    recommendedModels: ['gpt-4o', 'gpt-4o-mini', 'gpt-4-turbo'],
  },
  {
    id: 'CLAUDE',
    name: 'Anthropic Claude',
    tag: '极高安全风控 / 精准逻辑',
    defaultBaseUrl: 'https://api.anthropic.com/v1',
    defaultModel: 'claude-3-5-sonnet-20241022',
    recommendedModels: ['claude-3-5-sonnet-20241022', 'claude-3-haiku-20240307'],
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
      alert(`${exchangeType} 凭证配置已加密保存并热生效！`);
      setApiKey('');
      setSecretKey('');
      setPassphrase('');
      onRefresh();
    } catch (e: any) {
      alert('保存失败: ' + e.message);
    } finally {
      setSaving(false);
    }
  }

  // 注释：重置模拟仓
  async function handleResetPaper() {
    if (!window.confirm('确定要重置模拟仓资金为 10,000 USDT 吗？')) return;
    try {
      await NetWorkController.resetPaperTrading({ amount: 10000.0 });
      alert('模拟仓资金已成功重置为 10,000 USDT！');
      onRefresh();
    } catch (e: any) {
      alert('重置失败: ' + e.message);
    }
  }

  // 注释：保存单个大模型配置 (Key, Model, BaseUrl)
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
      // 2. 保存选用模型名称
      if (llmFormModel) {
        await NetWorkController.saveSystemConfig({
          configKey: `${p}_MODEL_NAME`,
          configGroup: 'LLM',
          configValue: llmFormModel.trim(),
          isEncrypted: 0,
          description: `${p} 选用模型`,
        });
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

      alert(`【${p}】配置已成功保存并热生效！`);
      onRefresh();
    } catch (e: any) {
      alert('保存大模型配置失败: ' + e.message);
    } finally {
      setSaving(false);
    }
  }

  // 注释：切换勾选策略决策使用的模型 (最多2个)
  function handleToggleStrategyProvider(pId: string) {
    if (selectedStrategyProviders.includes(pId)) {
      if (selectedStrategyProviders.length === 1) {
        alert('策略必须至少保留 1 个大模型作为量化大脑！');
        return;
      }
      setSelectedStrategyProviders((prev) => prev.filter((id) => id !== pId));
    } else {
      if (selectedStrategyProviders.length >= 2) {
        alert('策略决策模型最多选择 2 个！将启用双模型交叉验证。');
        return;
      }
      setSelectedStrategyProviders((prev) => [...prev, pId]);
    }
  }

  // 注释：应用并保存策略选用的模型组合
  async function handleApplyStrategyProviders() {
    if (selectedStrategyProviders.length === 0) {
      alert('请至少选择 1 个大模型！');
      return;
    }
    setSaving(true);
    try {
      const providerStr = selectedStrategyProviders.join(',');
      await NetWorkController.updateStrategyConfig({ llmProvider: providerStr });
      alert(`策略决策模型已设定为: [${providerStr}]，已热更新生效！`);
      onRefresh();
    } catch (e: any) {
      alert('应用策略模型配置失败: ' + e.message);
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

  // 注释：渲染当前编辑厂商的输入表单
  function renderEditingProviderForm() {
    const meta = LLM_PROVIDERS.find((p) => p.id === editingProvider) || LLM_PROVIDERS[0];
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
        </div>

        <div>
          <label className="block text-gray-300 mb-1 font-sans text-xs">API 基础地址 (Base URL)</label>
          <input
            type="text"
            value={llmFormBaseUrl}
            onChange={(e) => setLlmFormBaseUrl(e.target.value)}
            placeholder={meta.defaultBaseUrl}
            className="w-full bg-gray-950 border border-gray-700 rounded p-2 text-white placeholder-gray-500 focus:outline-none focus:border-purple-500 font-mono text-xs"
          />
        </div>

        <div className="flex justify-end pt-2">
          <button
            onClick={handleSaveCurrentLlmConfig}
            disabled={saving}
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
                  {conf?.hasKey && <span className="w-1.5 h-1.5 rounded-full bg-green-400" />}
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
