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
  entryPrice?: number;
  price: number;
  quantity: number;
  fee: number;
  fundingFee?: number;
  realizedPnl: number;
  realizedPnlPct: number;
  netRealizedPnl?: number;
  netRealizedPnlPct?: number;
  triggerReason: string;
  status: string;
  createTime: string;
}

export interface OrderHistoryResponse {
  list: TradeOrderItem[];
  total: number;
  pageNo: number;
  pageSize: number;
}
