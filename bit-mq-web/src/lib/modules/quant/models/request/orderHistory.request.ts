export interface OrderHistoryRequest {
  symbol?: string;
  action?: string;
  positionSide?: string;
  startTime?: string;
  endTime?: string;
  pageNo?: number;
  pageSize?: number;
}
