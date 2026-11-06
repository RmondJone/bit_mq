export interface SaveExchangeAccountRequest {
  exchangeType: string;
  accountName?: string;
  apiKey?: string;
  secretKey?: string;
  passphrase?: string;
  isTestnet?: number;
}
