export interface CostSummaryResponse {
  totalClosedTrades: number;
  windowDays: number;
  totalNotional: number;
  totalGrossPnl: number;
  totalFee: number;
  totalFundingFee: number;
  totalNetPnl: number;
  feeToGrossPct?: number | null;
  feeToNotionalPct?: number | null;
  fundingToGrossPct?: number | null;
  netToGrossPct?: number | null;
  avgFeePerTrade: number;
  avgFundingPerTrade: number;
  avgNetPnlPerTrade: number;
  winRatePct?: number | null;
  profitFactor?: number | null;
}
