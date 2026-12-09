import type { ShadowDecisionItem } from './shadowDecision.response';

export interface ShadowDecisionPageResponse {
  list: ShadowDecisionItem[];
  total: number;
  pageNo: number;
  pageSize: number;
}
