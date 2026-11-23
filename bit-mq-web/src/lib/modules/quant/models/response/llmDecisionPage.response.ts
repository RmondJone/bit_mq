import { LlmDecisionLogItem } from './llmDecision.response';

export interface LlmDecisionPageResponse {
  list: LlmDecisionLogItem[];
  total: number;
  pageNo: number;
  pageSize: number;
}
