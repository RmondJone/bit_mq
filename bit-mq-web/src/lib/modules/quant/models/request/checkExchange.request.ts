export interface CheckExchangeRequest {
  /**
   * 交易所类型: BINANCE, OKX, BYBIT
   */
  exchangeType: string;

  /**
   * 待测试的 API Key (若为空或包含掩码 *** 则读取后端已保存凭证)
   */
  apiKey?: string;

  /**
   * 待测试的 Secret Key (若为空或包含掩码 *** 则读取后端已保存凭证)
   */
  secretKey?: string;

  /**
   * 待测试的 Passphrase (OKX 专用)
   */
  passphrase?: string;

  /**
   * 是否使用测试网: 0-主网, 1-测试网
   */
  isTestnet?: number;
}

export interface SelectExchangeRequest {
  /**
   * 目标接入的唯一实盘交易所: BINANCE, OKX, BYBIT
   */
  exchangeType: string;
}
