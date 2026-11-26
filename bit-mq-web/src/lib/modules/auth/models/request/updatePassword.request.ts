export interface UpdatePasswordRequest {
  currentPassword: string;
  newUsername?: string;
  newPassword: string;
  totpCode?: string;
}
