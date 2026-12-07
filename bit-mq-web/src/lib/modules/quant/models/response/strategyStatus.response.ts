export interface StrategyStatusResponse {
  strategyStatus: string;
  currentState: string;
  stateDescription: string;
  activeSymbol: string;
  targetSymbols: string;
  leverage: number;
  llmProvider: string;
  klineTimeframes?: string;
  activeExchange?: string;
  totalBalance: number;
  availableBalance: number;
  todayPnl: number;
  todayPnlPct: number;
  activePositionsCount: number;
  maxActivePositions?: number;
  minMarginAmount?: number;
  hardStopLossPct?: number;
  circuitBreakerActive: number;
  closingInProgress?: boolean;
  closingRemaining?: number;
  closingSuccessCount?: number;
  closingFailedCount?: number;
  closingResult?: string;
  consecutiveLosses?: number;
  lossPaused?: boolean;
  lossPauseRemainingSeconds?: number;
}
