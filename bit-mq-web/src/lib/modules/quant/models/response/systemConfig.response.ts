export interface SystemConfigItem {
  configGroup: string;
  configKey: string;
  configValue: string;
  isEncrypted: number;
  description: string;
}

export interface SystemConfigListResponse {
  list: SystemConfigItem[];
}
