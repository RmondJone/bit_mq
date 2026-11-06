export interface ExchangeAccountResponse {
  exchangeType: string;
  accountName: string;
  hasApiKey: boolean;
  maskedApiKey: string;
  isTestnet: number;
  isPaperTrading: number;
  balanceUsdt: number;
  status: string;
}
