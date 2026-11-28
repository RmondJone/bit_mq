'use client';

import React from 'react';
import { LayoutDashboard, Sliders, Cpu, History } from 'lucide-react';

export type DashboardMobileTab = 'overview' | 'strategy' | 'brain' | 'orders';

interface Props {
  activeTab: DashboardMobileTab;
  onTabChange: (tab: DashboardMobileTab) => void;
  activePositionsCount: number;
  isStrategyRunning: boolean;
}

interface NavItemConfig {
  key: DashboardMobileTab;
  label: string;
}

const NAV_ITEMS: NavItemConfig[] = [
  { key: 'overview', label: '总览' },
  { key: 'strategy', label: '策略' },
  { key: 'brain', label: 'AI大脑' },
  { key: 'orders', label: '订单' },
];

// 注释：移动端 App 底部固定导航栏组件（仅在中小屏展示）
// 时间：2026/11/28
// 作者：郭翰林
export function MobileBottomNav({
  activeTab,
  onTabChange,
  activePositionsCount,
  isStrategyRunning,
}: Props) {
  // 注释：渲染单个底部导航图标
  function renderTabIcon(tabKey: DashboardMobileTab, isActive: boolean) {
    const iconClass = `w-5 h-5 transition-transform duration-150 ${isActive ? 'scale-110' : ''}`;
    if (tabKey === 'overview') {
      return <LayoutDashboard className={iconClass} />;
    }
    if (tabKey === 'strategy') {
      return <Sliders className={iconClass} />;
    }
    if (tabKey === 'brain') {
      return <Cpu className={iconClass} />;
    }
    return <History className={iconClass} />;
  }

  // 注释：渲染导航角标与运行状态点
  function renderTabBadge(tabKey: DashboardMobileTab) {
    if (tabKey === 'overview' && activePositionsCount > 0) {
      return (
        <span className="absolute -top-1 -right-2 min-w-[16px] h-4 px-1 rounded-full bg-crypto-green text-[#0b0e11] text-[10px] font-extrabold font-mono flex items-center justify-center shadow">
          {activePositionsCount}
        </span>
      );
    }
    if ((tabKey === 'strategy' || tabKey === 'brain') && isStrategyRunning) {
      return (
        <span className="absolute -top-0.5 -right-1 w-2 h-2 rounded-full bg-crypto-green ring-2 ring-[#131722] animate-pulse" />
      );
    }
    return null;
  }

  // 注释：渲染单个底部标签按钮
  function renderNavItem(item: NavItemConfig) {
    const isActive = activeTab === item.key;

    return (
      <button
        key={item.key}
        type="button"
        onClick={() => onTabChange(item.key)}
        className={`relative flex-1 flex flex-col items-center justify-center py-2 transition-colors ${
          isActive ? 'text-yellow-400' : 'text-gray-400 active:text-gray-200'
        }`}
      >
        {isActive && (
          <span className="absolute top-0 w-8 h-0.5 rounded-full bg-yellow-400" />
        )}
        <div className="relative">
          {renderTabIcon(item.key, isActive)}
          {renderTabBadge(item.key)}
        </div>
        <span className={`text-[11px] mt-1 tracking-wide ${isActive ? 'font-bold' : 'font-medium'}`}>
          {item.label}
        </span>
      </button>
    );
  }

  return (
    <nav
      aria-label="移动端主导航"
      className="md:hidden fixed bottom-0 inset-x-0 z-40 bg-[#131722]/95 backdrop-blur-lg border-t border-crypto-border shadow-[0_-8px_24px_rgba(0,0,0,0.45)] pb-[env(safe-area-inset-bottom)]"
    >
      <div className="flex items-stretch justify-around max-w-md mx-auto px-2">
        {NAV_ITEMS.map(renderNavItem)}
      </div>
    </nav>
  );
}
