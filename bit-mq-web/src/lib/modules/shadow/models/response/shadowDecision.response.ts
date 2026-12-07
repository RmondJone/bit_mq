export interface ShadowDecisionItem {
  id: number;
  provider: string;
  symbol: string;
  decision: string;
  confidence: number;
  minConfidence?: number | null;
  marketRegime?: string | null;
  decisionPrice?: number | null;
  atr?: number | null;
  leverage?: number | null;
  hardStopPct?: number | null;
  stopPricePct?: number | null;
  oldRequiredSpacePct?: number | null;
  newRequiredSpacePct?: number | null;
  nearestStrongDistPct?: number | null;
  oldSpacePass?: number | null;
  newSpacePass?: number | null;
  confidencePass?: number | null;
  regimePass?: number | null;
  overallPass?: number | null;
  interceptReason?: string | null;
  reasoning?: string | null;
  riskWarning?: string | null;
  forward1hPct?: number | null;
  forward4hPct?: number | null;
  forward24hPct?: number | null;
  correct1h?: number | null;
  correct4h?: number | null;
  correct24h?: number | null;
  evaluatedTime?: string | null;
  createTime: string;
}

export interface ShadowDecisionListResponse {
  list: ShadowDecisionItem[];
  total: number;
}
