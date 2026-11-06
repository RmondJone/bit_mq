'use client';

import React, { useState, useEffect } from 'react';
import { X, Key, Cpu, RotateCcw, Save, ShieldCheck } from 'lucide-react';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import { ExchangeAccountResponse } from '@/lib/modules/quant/models/response/exchangeAccount.response';

interface Props {
  isOpen: boolean;
  onClose: () => void;
  onRefresh: () => void;
}

// 注释：系统运行时动态配置与交易所/大模型密钥管理弹窗
// 时间：2026/11/6
// 作者：BitQuant
export function SystemSettingsModal({ isOpen, onClose, onRefresh }: Props) {
  const [activeTab, setActiveTab] = useState<'EXCHANGE' | 'LLM'>('EXCHANGE');
  const [exchangeType, setExchangeType] = useState('BINANCE');
  const [apiKey, setApiKey] = useState('');
  const [secretKey, setSecretKey] = useState('');
  const [passphrase, setPassphrase] = useState('');
  const [isTestnet, setIsTestnet] = useState(0);

  // LLM Key 状态
  const [deepSeekKey, setDeepSeekKey] = useState('');
  const [openAiKey, setOpenAiKey] = useState('');
  const [claudeKey, setClaudeKey] = useState('');
  const [geminiKey, setGeminiKey] = useState('');

  const [saving, setSaving] = useState(false);

  useEffect(() => {
    if (isOpen) {
      loadSettings();
    }
  }, [isOpen]);

  async function loadSettings() {
    try {
      const cfgRes = await NetWorkController.getSystemConfigs();
      if (cfgRes?.data?.list) {
        for (const item of cfgRes.data.list) {
          if (item.configKey === 'DEEPSEEK_API_KEY') setDeepSeekKey(item.configValue);
          if (item.configKey === 'OPENAI_API_KEY') setOpenAiKey(item.configValue);
          if (item.configKey === 'CLAUDE_API_KEY') setClaudeKey(item.configValue);
          if (item.configKey === 'GEMINI_API_KEY') setGeminiKey(item.configValue);
        }
      }
    } catch (e) {
      console.warn('获取配置失败:', e);
    }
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

  // 注释：保存大模型密钥
  async function handleSaveLlmKeys() {
    setSaving(true);
    try {
      if (deepSeekKey && !deepSeekKey.includes('***')) {
        await NetWorkController.saveSystemConfig({ configKey: 'DEEPSEEK_API_KEY', configGroup: 'LLM', configValue: deepSeekKey, isEncrypted: 1 });
      }
      if (openAiKey && !openAiKey.includes('***')) {
        await NetWorkController.saveSystemConfig({ configKey: 'OPENAI_API_KEY', configGroup: 'LLM', configValue: openAiKey, isEncrypted: 1 });
      }
      if (claudeKey && !claudeKey.includes('***')) {
        await NetWorkController.saveSystemConfig({ configKey: 'CLAUDE_API_KEY', configGroup: 'LLM', configValue: claudeKey, isEncrypted: 1 });
      }
      if (geminiKey && !geminiKey.includes('***')) {
        await NetWorkController.saveSystemConfig({ configKey: 'GEMINI_API_KEY', configGroup: 'LLM', configValue: geminiKey, isEncrypted: 1 });
      }
      alert('大模型 Key 配置已完成保存与热生效！');
      onRefresh();
    } catch (e: any) {
      alert('保存大模型配置失败: ' + e.message);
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

  // 注释：渲染大模型 API Key 配置
  function renderLlmTab() {
    return (
      <div className="space-y-4 text-xs font-mono">
        <div>
          <label className="block text-gray-300 mb-1 font-sans">DeepSeek API Key (推荐: 性价比最高)</label>
          <input
            type="password"
            value={deepSeekKey}
            onChange={(e) => setDeepSeekKey(e.target.value)}
            placeholder="sk-..."
            className="w-full bg-gray-900 border border-gray-700 rounded p-2 text-white placeholder-gray-500 focus:outline-none focus:border-purple-500"
          />
        </div>

        <div>
          <label className="block text-gray-300 mb-1 font-sans">OpenAI API Key (GPT-4o)</label>
          <input
            type="password"
            value={openAiKey}
            onChange={(e) => setOpenAiKey(e.target.value)}
            placeholder="sk-..."
            className="w-full bg-gray-900 border border-gray-700 rounded p-2 text-white placeholder-gray-500 focus:outline-none focus:border-purple-500"
          />
        </div>

        <div>
          <label className="block text-gray-300 mb-1 font-sans">Anthropic Claude API Key (Claude 3.5 Sonnet)</label>
          <input
            type="password"
            value={claudeKey}
            onChange={(e) => setClaudeKey(e.target.value)}
            placeholder="sk-ant-..."
            className="w-full bg-gray-900 border border-gray-700 rounded p-2 text-white placeholder-gray-500 focus:outline-none focus:border-purple-500"
          />
        </div>

        <div>
          <label className="block text-gray-300 mb-1 font-sans">Google Gemini API Key (Gemini 2.5)</label>
          <input
            type="password"
            value={geminiKey}
            onChange={(e) => setGeminiKey(e.target.value)}
            placeholder="AIzaSy..."
            className="w-full bg-gray-900 border border-gray-700 rounded p-2 text-white placeholder-gray-500 focus:outline-none focus:border-purple-500"
          />
        </div>

        <div className="flex justify-end pt-4 border-t border-gray-800">
          <button
            onClick={handleSaveLlmKeys}
            disabled={saving}
            className="flex items-center gap-1.5 px-5 py-2 bg-purple-600 hover:bg-purple-500 text-white text-xs font-bold rounded font-sans shadow"
          >
            <Save className="w-3.5 h-3.5" />
            保存大模型密钥配置 (热生效)
          </button>
        </div>
      </div>
    );
  }

  if (!isOpen) return null;

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 backdrop-blur-sm p-4">
      <div className="w-full max-w-xl bg-crypto-card border border-crypto-border rounded-xl shadow-2xl overflow-hidden animate-in fade-in zoom-in-95 duration-150">
        <div className="flex items-center justify-between px-6 py-4 border-b border-crypto-border">
          <div className="flex items-center gap-2">
            <ShieldCheck className="w-5 h-5 text-crypto-green" />
            <h2 className="text-base font-bold text-white">系统运行时参数与密钥配置中心</h2>
          </div>
          <button onClick={onClose} className="text-gray-400 hover:text-white transition-all">
            <X className="w-5 h-5" />
          </button>
        </div>

        {/* 标签栏 */}
        <div className="flex border-b border-crypto-border bg-gray-900/60 text-xs">
          <button
            onClick={() => setActiveTab('EXCHANGE')}
            className={`flex-1 py-3 font-semibold flex items-center justify-center gap-2 border-b-2 transition-all ${activeTab === 'EXCHANGE' ? 'border-yellow-500 text-yellow-400 bg-crypto-card' : 'border-transparent text-gray-400 hover:text-gray-200'}`}
          >
            <Key className="w-4 h-4" />
            交易所 API Key 与模拟盘配置
          </button>
          <button
            onClick={() => setActiveTab('LLM')}
            className={`flex-1 py-3 font-semibold flex items-center justify-center gap-2 border-b-2 transition-all ${activeTab === 'LLM' ? 'border-purple-500 text-purple-400 bg-crypto-card' : 'border-transparent text-gray-400 hover:text-gray-200'}`}
          >
            <Cpu className="w-4 h-4" />
            大模型 API Key 在线热配置
          </button>
        </div>

        <div className="p-6">
          {activeTab === 'EXCHANGE' ? renderExchangeTab() : renderLlmTab()}
        </div>
      </div>
    </div>
  );
}
