export interface LlmDecisionPageRequest {
  symbol?: string;
  decision?: string;
  startTime?: string;
  endTime?: string;
  pageNo?: number;
  pageSize?: number;
}
