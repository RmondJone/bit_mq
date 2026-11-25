export interface ExchangeAccountInfo {
  querySuccess: boolean;
  exchangeType: string;
  environment?: string;
  uid?: string;
  accountLabel?: string;
  vipLevel?: string;
  accountMode?: string;
  positionMode?: string;
  canTrade?: boolean;
  permissions?: string;
  ipBound?: string;
  totalEquityUsdt?: number;
  availableBalanceUsdt?: number;
  walletBalanceUsdt?: number;
  unrealizedPnlUsdt?: number;
  openPositionsCount?: number;
  assetSummary?: string;
  message?: string;
}

export interface CheckExchangeResponse {
  available: boolean;
  exchangeType: string;
  environment?: string;
  endpointUrl?: string;
  responseTimeMs: number;
  message: string;
  accountInfo?: ExchangeAccountInfo | null;
}
