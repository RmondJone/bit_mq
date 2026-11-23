'use client';

import React, { useState, useMemo, useEffect } from 'react';
import { Search, X, Plus, Check, Sparkles, RefreshCw } from 'lucide-react';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import { MarketSymbolResponse } from '@/lib/modules/quant/models/response/marketSymbol.response';

// 注释：保底精选币种列表 (包含 NVDAUSDT 等热门合约)
const FALLBACK_COINS: MarketSymbolResponse[] = [
  { symbol: 'NVDAUSDT', baseAsset: 'NVDA', settleCcy: 'USDT', displayName: 'NVIDIA Corp (英伟达)', category: '美股合约/合成资产', maxLeverage: 50 },
  { symbol: 'BTCUSDT', baseAsset: 'BTC', settleCcy: 'USDT', displayName: 'Bitcoin', category: '主流 Layer1', maxLeverage: 100 },
  { symbol: 'ETHUSDT', baseAsset: 'ETH', settleCcy: 'USDT', displayName: 'Ethereum', category: '主流 Layer1', maxLeverage: 100 },
  { symbol: 'SOLUSDT', baseAsset: 'SOL', settleCcy: 'USDT', displayName: 'Solana', category: '高性能公链', maxLeverage: 50 },
  { symbol: 'BNBUSDT', baseAsset: 'BNB', settleCcy: 'USDT', displayName: 'BNB Chain', category: '平台公链', maxLeverage: 50 },
  { symbol: 'DOGEUSDT', baseAsset: 'DOGE', settleCcy: 'USDT', displayName: 'Dogecoin', category: 'Meme 概念', maxLeverage: 50 },
  { symbol: 'PEPEUSDT', baseAsset: 'PEPE', settleCcy: 'USDT', displayName: 'Pepe', category: 'Meme 概念', maxLeverage: 50 },
  { symbol: 'XRPUSDT', baseAsset: 'XRP', settleCcy: 'USDT', displayName: 'Ripple', category: '支付协议', maxLeverage: 50 },
  { symbol: 'SUIUSDT', baseAsset: 'SUI', settleCcy: 'USDT', displayName: 'Sui Network', category: 'Move公链', maxLeverage: 50 },
  { symbol: 'AVAXUSDT', baseAsset: 'AVAX', settleCcy: 'USDT', displayName: 'Avalanche', category: '高性能公链', maxLeverage: 50 },
  { symbol: 'NEARUSDT', baseAsset: 'NEAR', settleCcy: 'USDT', displayName: 'NEAR Protocol', category: 'Layer1/AI', maxLeverage: 50 },
  { symbol: 'APTUSDT', baseAsset: 'APT', settleCcy: 'USDT', displayName: 'Aptos', category: 'Move公链', maxLeverage: 50 },
  { symbol: 'SHIBUSDT', baseAsset: 'SHIB', settleCcy: 'USDT', displayName: 'Shiba Inu', category: 'Meme 概念', maxLeverage: 50 },
  { symbol: 'LINKUSDT', baseAsset: 'LINK', settleCcy: 'USDT', displayName: 'Chainlink', category: '预言机', maxLeverage: 50 },
  { symbol: 'FETUSDT', baseAsset: 'FET', settleCcy: 'USDT', displayName: 'Artificial Superintelligence', category: 'AI概念', maxLeverage: 50 },
  { symbol: 'RENDERUSDT', baseAsset: 'RENDER', settleCcy: 'USDT', displayName: 'Render', category: 'AI/DePIN', maxLeverage: 50 },
  { symbol: 'UNIUSDT', baseAsset: 'UNI', settleCcy: 'USDT', displayName: 'Uniswap', category: 'DeFi', maxLeverage: 50 },
  { symbol: 'AAVEUSDT', baseAsset: 'AAVE', settleCcy: 'USDT', displayName: 'Aave', category: 'DeFi', maxLeverage: 50 },
];

interface AddCoinModalProps {
  isOpen: boolean;
  onClose: () => void;
  candidateCoins: string[];
  onAddCoin: (symbol: string) => void;
}

// 注释：添加币种选择与搜索弹窗组件
// 时间：2026/11/23
// 作者：BitQuant
export function AddCoinModal({ isOpen, onClose, candidateCoins, onAddCoin }: AddCoinModalProps) {
  const [searchKey, setSearchKey] = useState('');
  const [selectedCategory, setSelectedCategory] = useState<string>('全部');
  const [symbols, setSymbols] = useState<MarketSymbolResponse[]>(FALLBACK_COINS);
  const [loading, setLoading] = useState(false);

  // 注释：加载全量市场合约交易对数据 (含 NVDAUSDT 等 500+ 合约)
  async function loadMarketSymbols() {
    setLoading(true);
    try {
      const res = await NetWorkController.getMarketSymbols();
      if (res && res.data && Array.isArray(res.data) && res.data.length > 0) {
        setSymbols(res.data);
      }
    } catch (e) {
      console.warn('获取市场合约交易对列表失败，使用本地保底列表', e);
    } finally {
      setLoading(false);
    }
  }

  // 注释：弹窗打开时拉取最新合约列表
  useEffect(() => {
    if (isOpen) {
      loadMarketSymbols();
    } else {
      setSearchKey('');
      setSelectedCategory('全部');
    }
  }, [isOpen]);

  // 注释：监听 ESC 键关闭弹窗
  useEffect(() => {
    function handleKeyDown(e: KeyboardEvent) {
      if (e.key === 'Escape') {
        onClose();
      }
    }
    if (isOpen) {
      window.addEventListener('keydown', handleKeyDown);
    }
    return () => {
      window.removeEventListener('keydown', handleKeyDown);
    };
  }, [isOpen, onClose]);

  // 注释：计算所有可用分类
  const categories = useMemo(() => {
    const set = new Set<string>();
    symbols.forEach((item) => {
      if (item.category) set.add(item.category);
    });
    return ['全部', ...Array.from(set)];
  }, [symbols]);

  // 注释：过滤币种列表 (支持代码、标的、名称全量模糊搜索)
  const filteredCoins = useMemo(() => {
    const key = searchKey.trim().toUpperCase();
    return symbols.filter((item) => {
      const matchCat = selectedCategory === '全部' || item.category === selectedCategory;
      if (!matchCat) return false;
      if (!key) return true;
      return (
        item.symbol.toUpperCase().includes(key) ||
        item.baseAsset.toUpperCase().includes(key) ||
        (item.displayName && item.displayName.toUpperCase().includes(key)) ||
        (item.category && item.category.toUpperCase().includes(key))
      );
    });
  }, [searchKey, selectedCategory, symbols]);

  // 注释：规格化自定义输入的代币
  const customNormalizedSymbol = useMemo(() => {
    const raw = searchKey.trim().toUpperCase().replace(/[^A-Z0-9]/g, '');
    if (!raw) return '';
    return raw.endsWith('USDT') ? raw : `${raw}USDT`;
  }, [searchKey]);

  // 注释：检查是否已在当前展示列表中精确匹配
  const hasExactPresetMatch = useMemo(() => {
    if (!customNormalizedSymbol) return true;
    return symbols.some((c) => c.symbol === customNormalizedSymbol);
  }, [customNormalizedSymbol, symbols]);

  // 注释：处理搜索关键词变更
  function handleSearchChange(e: React.ChangeEvent<HTMLInputElement>) {
    setSearchKey(e.target.value);
  }

  // 注释：清空搜索输入
  function handleClearSearch() {
    setSearchKey('');
  }

  // 注释：选择分类标签
  function handleCategoryClick(cat: string) {
    setSelectedCategory(cat);
  }

  // 注释：添加币种到候选池
  function handleAddCoin(symbol: string) {
    onAddCoin(symbol);
  }

  // 注释：添加自定义币种代码
  function handleAddCustomCoin() {
    if (!customNormalizedSymbol) return;
    onAddCoin(customNormalizedSymbol);
    setSearchKey('');
  }

  // 注释：渲染头部
  function renderHeader() {
    return (
      <div className="flex items-center justify-between p-4 border-b border-crypto-border">
        <div className="flex items-center gap-2.5">
          <div className="w-8 h-8 rounded-lg bg-yellow-500/10 border border-yellow-500/30 flex items-center justify-center text-yellow-400">
            <Sparkles className="w-4 h-4" />
          </div>
          <div>
            <div className="flex items-center gap-2">
              <h3 className="text-base font-bold text-gray-100">选择并添加监控候选币种</h3>
              {loading && <RefreshCw className="w-3.5 h-3.5 text-yellow-500 animate-spin" />}
            </div>
            <p className="text-xs text-gray-400 mt-0.5">
              支持 OKX 全量 500+ 永续合约实时检索（含 NVDAUSDT 美股合约与加密货币）
            </p>
          </div>
        </div>
        <button
          onClick={onClose}
          className="p-1.5 rounded-lg text-gray-400 hover:text-white hover:bg-gray-800 transition-colors"
        >
          <X className="w-5 h-5" />
        </button>
      </div>
    );
  }

  // 注释：渲染搜索与分类栏
  function renderSearchAndFilter() {
    return (
      <div className="p-4 border-b border-crypto-border space-y-3">
        <div className="relative">
          <Search className="w-4 h-4 text-gray-400 absolute left-3 top-1/2 -translate-y-1/2" />
          <input
            type="text"
            value={searchKey}
            onChange={handleSearchChange}
            placeholder="搜索合约代码或标的，如 NVDA, BTC, PEPE, SUI..."
            className="w-full bg-gray-900 border border-crypto-border rounded-lg pl-9 pr-9 py-2 text-sm text-gray-100 placeholder-gray-500 focus:outline-none focus:border-yellow-500/60 focus:ring-1 focus:ring-yellow-500/60 transition-all font-mono"
            autoFocus
          />
          {searchKey && (
            <button
              onClick={handleClearSearch}
              className="absolute right-3 top-1/2 -translate-y-1/2 text-gray-400 hover:text-white"
            >
              <X className="w-4 h-4" />
            </button>
          )}
        </div>

        {/* 分类快捷筛选 */}
        <div className="flex items-center gap-1.5 overflow-x-auto pb-1 scrollbar-none text-xs">
          {categories.map((cat) => (
            <button
              key={cat}
              onClick={() => handleCategoryClick(cat)}
              className={`px-2.5 py-1 rounded-md text-xs whitespace-nowrap transition-all ${
                selectedCategory === cat
                  ? 'bg-yellow-500/20 text-yellow-400 border border-yellow-500/40 font-semibold'
                  : 'bg-gray-800/80 text-gray-400 hover:text-gray-200 border border-transparent'
              }`}
            >
              {cat}
            </button>
          ))}
        </div>
      </div>
    );
  }

  // 注释：渲染自定义代币添加快捷项
  function renderCustomCoinBanner() {
    if (!customNormalizedSymbol || hasExactPresetMatch) {
      return null;
    }
    const isAdded = candidateCoins.includes(customNormalizedSymbol);
    return (
      <div className="mx-4 my-2 p-3 rounded-lg bg-yellow-500/10 border border-yellow-500/30 flex items-center justify-between">
        <div>
          <div className="text-xs font-semibold text-yellow-400">未收录预设？直接添加自定义合约</div>
          <div className="text-sm font-mono font-bold text-white mt-0.5">{customNormalizedSymbol}</div>
        </div>
        <button
          onClick={handleAddCustomCoin}
          disabled={isAdded}
          className={`flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-xs font-bold transition-all ${
            isAdded
              ? 'bg-gray-800 text-gray-400 cursor-not-allowed border border-gray-700'
              : 'bg-yellow-500 hover:bg-yellow-400 text-gray-900 shadow-md font-semibold'
          }`}
        >
          {isAdded ? (
            <>
              <Check className="w-3.5 h-3.5" />
              已在池中
            </>
          ) : (
            <>
              <Plus className="w-3.5 h-3.5" />
              添加该代币
            </>
          )}
        </button>
      </div>
    );
  }

  // 注释：渲染单个币种列表项
  function renderCoinItem(coin: MarketSymbolResponse) {
    const isAdded = candidateCoins.includes(coin.symbol);
    const isStockToken = coin.category?.includes('美股') || coin.baseAsset === 'NVDA';

    return (
      <div
        key={coin.symbol}
        className={`flex items-center justify-between p-3 rounded-lg bg-gray-900/60 border transition-all ${
          isStockToken ? 'border-yellow-500/30 hover:border-yellow-500/60' : 'border-gray-800 hover:border-gray-700'
        }`}
      >
        <div className="flex items-center gap-3">
          <div
            className={`w-9 h-9 rounded-lg flex items-center justify-center font-bold text-xs font-mono border ${
              isStockToken
                ? 'bg-amber-900/30 border-amber-600/50 text-amber-300'
                : 'bg-gray-800 border-gray-700 text-yellow-400'
            }`}
          >
            {coin.baseAsset.slice(0, 4)}
          </div>
          <div>
            <div className="flex items-center gap-2">
              <span className="font-bold text-sm text-gray-100 font-mono">{coin.symbol}</span>
              {coin.category && (
                <span
                  className={`text-[10px] px-1.5 py-0.5 rounded border ${
                    isStockToken
                      ? 'bg-amber-900/40 border-amber-600/50 text-amber-300 font-medium'
                      : 'bg-gray-800 text-gray-400 border-gray-700'
                  }`}
                >
                  {coin.category}
                </span>
              )}
            </div>
            <div className="text-xs text-gray-400 mt-0.5">{coin.displayName || coin.baseAsset}</div>
          </div>
        </div>

        <button
          onClick={() => handleAddCoin(coin.symbol)}
          disabled={isAdded}
          className={`flex items-center gap-1 px-3 py-1.5 rounded-lg text-xs font-semibold transition-all ${
            isAdded
              ? 'bg-emerald-950/40 border border-emerald-600/40 text-emerald-400 cursor-default'
              : 'bg-gray-800 hover:bg-gray-700 border border-gray-700 text-gray-200 hover:text-white'
          }`}
        >
          {isAdded ? (
            <>
              <Check className="w-3.5 h-3.5" />
              已在池中
            </>
          ) : (
            <>
              <Plus className="w-3.5 h-3.5" />
              加入候选池
            </>
          )}
        </button>
      </div>
    );
  }

  // 注释：渲染币种网格列表
  function renderCoinList() {
    return (
      <div className="p-4 max-h-80 overflow-y-auto space-y-2">
        {filteredCoins.length === 0 ? (
          <div className="py-8 text-center text-gray-500 text-xs">
            暂无匹配合约，您可以在上方搜索框输入并点击添加自定义合约
          </div>
        ) : (
          filteredCoins.slice(0, 100).map(renderCoinItem)
        )}
      </div>
    );
  }

  // 注释：渲染弹窗底部说明
  function renderFooter() {
    return (
      <div className="flex items-center justify-between p-4 border-t border-crypto-border bg-gray-900/40 text-xs">
        <div className="text-gray-400">
          已收录合约 <span className="font-mono text-yellow-400 font-bold">{symbols.length}</span> 个（当前候选池{' '}
          <span className="font-mono text-crypto-green font-bold">{candidateCoins.length}</span> 个）
        </div>
        <button
          onClick={onClose}
          className="px-4 py-1.5 rounded-lg bg-yellow-500 hover:bg-yellow-400 text-gray-950 font-bold transition-all shadow"
        >
          完成
        </button>
      </div>
    );
  }

  if (!isOpen) return null;

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/70 backdrop-blur-sm animate-in fade-in duration-200">
      <div
        className="w-full max-w-lg bg-crypto-card border border-crypto-border rounded-xl shadow-2xl overflow-hidden flex flex-col"
        onClick={(e) => e.stopPropagation()}
      >
        {renderHeader()}
        {renderSearchAndFilter()}
        {renderCustomCoinBanner()}
        {renderCoinList()}
        {renderFooter()}
      </div>
    </div>
  );
}
