export interface AuthTokenResponse {
  accessToken: string;
  refreshToken: string;
  expiresIn: number;
  refreshExpiresIn: number;
  username: string;
  totpEnabled: boolean;
}

export interface AuthLoginResponse {
  requires2fa: boolean;
  tempToken?: string | null;
  accessToken?: string | null;
  refreshToken?: string | null;
  expiresIn?: number | null;
  refreshExpiresIn?: number | null;
  username?: string | null;
  totpEnabled?: boolean | null;
}
