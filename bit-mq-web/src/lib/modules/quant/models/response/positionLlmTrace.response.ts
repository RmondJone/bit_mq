export interface PositionLlmTraceResponse {
  positionId: number;
  symbol: string;
  side: string;
  llmProvider?: string;
  confidence?: number;
  marketRegime?: string;
  openTime?: string;
  llmPrompt?: string;
  llmRawResponse?: string;
  openReason?: string;
  riskWarning?: string;
}
