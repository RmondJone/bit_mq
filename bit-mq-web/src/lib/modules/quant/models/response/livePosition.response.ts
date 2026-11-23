export interface LivePositionResponse {
  id: number;
  exchangeType: string;
  symbol: string;
  side: string;
  entryPrice: number;
  markPrice: number;
  quantity: number;
  marginAmount: number;
  leverage: number;
  liquidationPrice?: number;
  unrealizedPnl: number;
  unrealizedPnlPct: number;
  openFee?: number;
  estimatedCloseFee?: number;
  accumulatedFundingFee?: number;
  netUnrealizedPnl?: number;
  netUnrealizedPnlPct?: number;
  peakPnlPct: number;
  highestLadderTier: number;
  retraceCount: number;
  status: string;
  openTime: string;
}
