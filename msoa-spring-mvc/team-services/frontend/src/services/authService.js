import { API_URLS } from "../config/backend";
import { apiRequest } from "./apiClient";
import { beginLogin, endSession, sessionToken } from "./oidc";

export const authService = {
  login(destination) {
    return beginLogin(false, destination);
  },
  register(destination) {
    return beginLogin(true, destination);
  },
  async logout() {
    endSession();
  },
  async getCurrentUser() {
    if (!await sessionToken()) return null;
    return apiRequest(API_URLS.AUTH, "/api/auth/me");
  }
};
