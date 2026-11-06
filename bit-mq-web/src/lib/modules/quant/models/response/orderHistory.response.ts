export interface TradeOrderItem {
  id: number;
  exchangeType: string;
  symbol: string;
  orderId: string;
  clientOrderId?: string;
  side: string;
  positionSide: string;
  action: string;
  orderType: string;
  price: number;
  quantity: number;
  fee: number;
  realizedPnl: number;
  realizedPnlPct: number;
  triggerReason: string;
  status: string;
  isPaper: number;
  createTime: string;
}

export interface OrderHistoryResponse {
  list: TradeOrderItem[];
  total: number;
  pageNo: number;
  pageSize: number;
}
