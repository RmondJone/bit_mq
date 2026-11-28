'use client';

import React, { useState, useEffect, useRef, useMemo } from 'react';
import { Filter, Search, X, ChevronDown, Check } from 'lucide-react';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import { MarketSymbolResponse } from '@/lib/modules/quant/models/response/marketSymbol.response';

// 注释：保底精选币种列表 (包含 NVDAUSDT 等热门合约)
// 时间：2026/11/23
// 作者：BitQuant
const FALLBACK_COINS: MarketSymbolResponse[] = [
  { symbol: 'BTCUSDT', baseAsset: 'BTC', settleCcy: 'USDT', displayName: 'Bitcoin', category: '主流 Layer1', maxLeverage: 100 },
  { symbol: 'ETHUSDT', baseAsset: 'ETH', settleCcy: 'USDT', displayName: 'Ethereum', category: '主流 Layer1', maxLeverage: 100 },
  { symbol: 'SOLUSDT', baseAsset: 'SOL', settleCcy: 'USDT', displayName: 'Solana', category: '高性能公链', maxLeverage: 50 },
  { symbol: 'BNBUSDT', baseAsset: 'BNB', settleCcy: 'USDT', displayName: 'BNB Chain', category: '平台公链', maxLeverage: 50 },
  { symbol: 'DOGEUSDT', baseAsset: 'DOGE', settleCcy: 'USDT', displayName: 'Dogecoin', category: 'Meme 概念', maxLeverage: 50 },
  { symbol: 'NVDAUSDT', baseAsset: 'NVDA', settleCcy: 'USDT', displayName: 'NVIDIA Corp (英伟达)', category: '美股合约/合成资产', maxLeverage: 50 },
  { symbol: 'KORUUSDT', baseAsset: 'KORU', settleCcy: 'USDT', displayName: 'Direxion 韩国3倍做多', category: '美股合约/合成资产', maxLeverage: 20 },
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

interface SymbolSearchFilterProps {
  value: string;
  onChange: (symbol: string) => void;
  className?: string;
  placeholder?: string;
  fullWidth?: boolean;
}

// 注释：历史订单与决策历史交易对动态搜索过滤选择器
// 时间：2026/11/23
// 作者：BitQuant
export function SymbolSearchFilter({
  value,
  onChange,
  className = '',
  placeholder = '全部币种 (ALL)',
  fullWidth = false,
}: SymbolSearchFilterProps) {
  const [symbols, setSymbols] = useState<MarketSymbolResponse[]>(FALLBACK_COINS);
  const [isOpen, setIsOpen] = useState(false);
  const [searchKey, setSearchKey] = useState('');
  const [selectedCategory, setSelectedCategory] = useState('全部');
  const [loading, setLoading] = useState(false);

  const containerRef = useRef<HTMLDivElement>(null);
  const inputRef = useRef<HTMLInputElement>(null);

  // 注释：从接口异步拉取全量可交易合约币种
  // 时间：2026/11/23
  // 作者：BitQuant
  async function loadMarketSymbols() {
    setLoading(true);
    try {
      const res = await NetWorkController.getMarketSymbols();
      if (res && res.data && Array.isArray(res.data) && res.data.length > 0) {
        setSymbols(res.data);
      }
    } catch (e) {
      console.warn('获取市场币种列表失败，使用本地兜底列表:', e);
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    loadMarketSymbols();
  }, []);

  // 注释：处理外部点击与ESC关闭浮层
  useEffect(() => {
    function handleClickOutside(event: MouseEvent) {
      if (containerRef.current && !containerRef.current.contains(event.target as Node)) {
        setIsOpen(false);
      }
    }

    function handleKeyDown(event: KeyboardEvent) {
      if (event.key === 'Escape') {
        setIsOpen(false);
      }
    }

    if (isOpen) {
      document.addEventListener('mousedown', handleClickOutside);
      document.addEventListener('keydown', handleKeyDown);
    }
    return () => {
      document.removeEventListener('mousedown', handleClickOutside);
      document.removeEventListener('keydown', handleKeyDown);
    };
  }, [isOpen]);

  // 注释：提取所有分类
  const categories = useMemo(() => {
    const catSet = new Set<string>();
    symbols.forEach((item) => {
      if (item.category) catSet.add(item.category);
    });
    return ['全部', ...Array.from(catSet)];
  }, [symbols]);

  // 注释：模糊过滤所有匹配的币种
  const filteredSymbols = useMemo(() => {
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
  }, [symbols, searchKey, selectedCategory]);

  // 注释：规格化自定义输入的代币代码
  const customNormalizedSymbol = useMemo(() => {
    const raw = searchKey.trim().toUpperCase().replace(/[^A-Z0-9]/g, '');
    if (!raw) return '';
    return raw.endsWith('USDT') ? raw : `${raw}USDT`;
  }, [searchKey]);

  // 注释：是否已有精确匹配
  const hasExactMatch = useMemo(() => {
    if (!customNormalizedSymbol) return true;
    return symbols.some((item) => item.symbol === customNormalizedSymbol);
  }, [symbols, customNormalizedSymbol]);

  // 注释：处理选择币种事件
  function handleSelectSymbol(symbol: string) {
    onChange(symbol);
    setIsOpen(false);
    setSearchKey('');
  }

  // 注释：处理一键清空重置
  function handleClearFilter(e: React.MouseEvent) {
    e.stopPropagation();
    onChange('');
    setSearchKey('');
  }

  // 注释：处理展开或收起下拉菜单
  function handleToggleOpen() {
    setIsOpen((prev) => {
      const next = !prev;
      if (next) {
        setTimeout(() => inputRef.current?.focus(), 50);
      }
      return next;
    });
  }

  // 注释：处理搜索框回车快速应用
  function handleInputKeyDown(e: React.KeyboardEvent<HTMLInputElement>) {
    if (e.key === 'Enter') {
      if (filteredSymbols.length > 0) {
        handleSelectSymbol(filteredSymbols[0].symbol);
      } else if (customNormalizedSymbol) {
        handleSelectSymbol(customNormalizedSymbol);
      }
    }
  }

  // 注释：渲染分类筛选标签栏
  function renderCategoryTags() {
    return (
      <div className="flex items-center gap-1.5 px-3 py-2 border-b border-gray-800 overflow-x-auto no-scrollbar">
        {categories.map((cat) => (
          <button
            key={cat}
            type="button"
            onClick={() => setSelectedCategory(cat)}
            className={`px-2 py-0.5 text-[11px] rounded whitespace-nowrap transition-all ${
              selectedCategory === cat
                ? 'bg-blue-600 text-white font-bold'
                : 'bg-gray-800 text-gray-400 hover:text-gray-200'
            }`}
          >
            {cat}
          </button>
        ))}
      </div>
    );
  }

  // 注释：渲染下拉币种项列表
  function renderSymbolList() {
    return (
      <div className="max-h-56 overflow-y-auto divide-y divide-gray-800/50">
        <button
          type="button"
          onClick={() => handleSelectSymbol('')}
          className={`w-full px-3 py-2 flex items-center justify-between text-left text-xs transition-colors hover:bg-gray-800/60 ${
            !value ? 'bg-blue-900/30 text-blue-400 font-bold' : 'text-gray-300'
          }`}
        >
          <div className="flex items-center gap-2">
            <span>全部币种流水</span>
            <span className="text-[10px] text-gray-500">(ALL)</span>
          </div>
          {!value && <Check className="w-3.5 h-3.5 text-blue-400" />}
        </button>

        {filteredSymbols.map((item) => {
          const isSelected = value === item.symbol;
          return (
            <button
              key={item.symbol}
              type="button"
              onClick={() => handleSelectSymbol(item.symbol)}
              className={`w-full px-3 py-2 flex items-center justify-between text-left text-xs transition-colors hover:bg-gray-800/60 ${
                isSelected ? 'bg-blue-900/30 text-blue-400 font-bold' : 'text-gray-300'
              }`}
            >
              <div className="flex items-center gap-2">
                <span className="font-mono font-medium text-white">{item.symbol}</span>
                {item.displayName && (
                  <span className="text-[11px] text-gray-400 truncate max-w-[120px]">{item.displayName}</span>
                )}
                {item.category && (
                  <span className="text-[9px] px-1.5 py-0.2 rounded bg-gray-800 text-gray-400 border border-gray-700">
                    {item.category}
                  </span>
                )}
              </div>
              {isSelected && <Check className="w-3.5 h-3.5 text-blue-400" />}
            </button>
          );
        })}

        {filteredSymbols.length === 0 && (
          <div className="py-4 text-center text-xs text-gray-500">
            {customNormalizedSymbol ? (
              <button
                type="button"
                onClick={() => handleSelectSymbol(customNormalizedSymbol)}
                className="px-3 py-1.5 bg-blue-600 hover:bg-blue-500 text-white rounded text-xs transition-all"
              >
                搜索自定义代币: {customNormalizedSymbol}
              </button>
            ) : (
              '无匹配交易对'
            )}
          </div>
        )}
      </div>
    );
  }

  // 注释：渲染下拉浮层
  function renderDropdownMenu() {
    if (!isOpen) return null;

    return (
      <div
        className={`absolute ${
          fullWidth
            ? 'left-0 sm:left-auto right-0 w-[min(20rem,calc(100vw-2rem))] sm:w-80'
            : 'left-0 sm:left-auto sm:right-0 w-[min(19rem,calc(100vw-2.5rem))] sm:w-80'
        } top-full mt-1.5 bg-crypto-card border border-crypto-border rounded-lg shadow-2xl z-50 overflow-hidden`}
      >
        <div className="p-2 border-b border-gray-800">
          <div className="flex items-center gap-2 px-2.5 py-1.5 bg-gray-900/80 rounded border border-gray-700 focus-within:border-blue-500">
            <Search className="w-3.5 h-3.5 text-gray-400 shrink-0" />
            <input
              ref={inputRef}
              type="text"
              value={searchKey}
              onChange={(e) => setSearchKey(e.target.value)}
              onKeyDown={handleInputKeyDown}
              placeholder="搜索所有币种/标的/分类..."
              className="w-full bg-transparent text-xs text-gray-200 placeholder-gray-500 focus:outline-none"
            />
            {searchKey && (
              <button type="button" onClick={() => setSearchKey('')} className="text-gray-400 hover:text-white">
                <X className="w-3 h-3" />
              </button>
            )}
          </div>
        </div>

        {renderCategoryTags()}
        {renderSymbolList()}

        <div className="px-3 py-1.5 bg-gray-950/80 border-t border-gray-800 text-[10px] text-gray-500 flex justify-between items-center">
          <span>共 {symbols.length} 个合约交易对</span>
          <span>按 ESC 或点击外部收起</span>
        </div>
      </div>
    );
  }

  return (
    <div ref={containerRef} className={`relative text-left ${fullWidth ? 'w-full' : 'inline-block'} ${className}`}>
      <div
        onClick={handleToggleOpen}
        className={`flex items-center justify-between gap-1.5 text-xs px-2.5 py-1.5 rounded border cursor-pointer select-none transition-all ${
          fullWidth ? 'w-full h-[34px]' : ''
        } ${
          value
            ? 'bg-blue-950/40 border-blue-600 text-blue-300 font-medium'
            : 'bg-[#131722] border-crypto-border text-gray-300 hover:border-gray-600'
        }`}
        title="选择或搜索币种"
      >
        <div className="flex items-center gap-1.5 truncate">
          <Filter className="w-3.5 h-3.5 text-blue-400 shrink-0" />
          <span className="font-mono text-xs truncate">{value ? value : placeholder}</span>
        </div>

        <div className="flex items-center gap-1 shrink-0">
          {value && (
            <button
              type="button"
              onClick={handleClearFilter}
              className="p-0.5 hover:bg-blue-800/50 rounded-full transition-all text-blue-300 hover:text-white ml-1"
              title="清空筛选"
            >
              <X className="w-3 h-3" />
            </button>
          )}
          <ChevronDown className={`w-3.5 h-3.5 text-gray-400 transition-transform ${isOpen ? 'rotate-180' : ''}`} />
        </div>
      </div>

      {renderDropdownMenu()}
    </div>
  );
}
