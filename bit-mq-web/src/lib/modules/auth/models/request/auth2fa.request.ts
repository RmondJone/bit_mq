export interface Auth2FaSetupRequest {
  currentPassword: string;
}

export interface Auth2FaEnableRequest {
  code: string;
}

export interface Auth2FaDisableRequest {
  currentPassword: string;
  code: string;
}
