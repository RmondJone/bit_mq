export interface MarketSymbolResponse {
  symbol: string;
  baseAsset: string;
  settleCcy: string;
  displayName: string;
  category: string;
  maxLeverage?: number;
}
