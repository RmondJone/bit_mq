import type { ShadowDecisionItem } from './shadowDecision.response';

export interface ShadowDecisionDetailResponse extends ShadowDecisionItem {
  reasoning?: string | null;
  riskWarning?: string | null;
  prompt?: string | null;
  rawResponse?: string | null;
  marketContextJson?: string | null;
}
