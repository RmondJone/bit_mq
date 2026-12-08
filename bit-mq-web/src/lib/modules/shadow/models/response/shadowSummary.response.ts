export interface ShadowSummaryResponse {
  total: number;
  buyLongCount: number;
  sellShortCount: number;
  holdCount: number;
  oldSpacePassCount: number;
  newSpacePassCount: number;
  overallPassCount: number;
  evaluatedCount: number;
  directionalCount: number;
  evaluated1hCount: number;
  evaluated4hCount: number;
  evaluated24hCount: number;
  blockedByNewGateCount: number;
  blockedAvgForward1hPct?: number | null;
  blockedAvgForward4hPct?: number | null;
  blockedAvgForward24hPct?: number | null;
  allowedAvgForward1hPct?: number | null;
  allowedAvgForward4hPct?: number | null;
  allowedAvgForward24hPct?: number | null;
  accuracy1hPct?: number | null;
  accuracy4hPct?: number | null;
  accuracy24hPct?: number | null;
}
