export interface ExchangeAccountResponse {
  exchangeType: string;
  accountName: string;
  hasApiKey: boolean;
  maskedApiKey: string;
  hasSecretKey?: boolean;
  maskedSecretKey?: string;
  hasPassphrase?: boolean;
  isTestnet: number;
  isPaperTrading: number;
  balanceUsdt: number;
  availableBalanceUsdt?: number;
  status: string;
  isActive?: boolean;
}
