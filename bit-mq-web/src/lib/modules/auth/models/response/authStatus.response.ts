export interface AuthStatusResponse {
  initialized: boolean;
  authenticated: boolean;
  username?: string | null;
  totpEnabled?: boolean | null;
}
