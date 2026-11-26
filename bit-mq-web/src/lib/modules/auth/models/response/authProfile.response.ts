export interface AuthProfileResponse {
  username: string;
  totpEnabled: boolean;
  lastLoginTime?: string | null;
  createTime?: string | null;
}

export interface TotpSetupResponse {
  secret: string;
  otpauthUri: string;
}
