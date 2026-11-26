export interface AuthLoginRequest {
  username: string;
  password: string;
}

export interface Auth2FaVerifyRequest {
  tempToken: string;
  code: string;
}
