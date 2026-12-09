export interface ShadowDecisionPageRequest {
  symbol?: string;
  decision?: string;
  directionalOnly?: boolean;
  overallPass?: number | null;
  startTime?: string;
  endTime?: string;
  pageNo: number;
  pageSize: number;
}
