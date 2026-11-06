export interface SaveSystemConfigRequest {
  configKey: string;
  configGroup?: string;
  configValue: string;
  isEncrypted?: number;
  description?: string;
}
