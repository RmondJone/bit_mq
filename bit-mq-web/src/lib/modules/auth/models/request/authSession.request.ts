export interface AuthRefreshRequest {
  refreshToken: string;
}

export interface AuthLogoutRequest {
  refreshToken?: string;
  logoutAll?: boolean;
}
