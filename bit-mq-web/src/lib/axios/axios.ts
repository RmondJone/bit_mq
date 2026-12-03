import axios, { AxiosRequestConfig, InternalAxiosRequestConfig } from 'axios';
import { ApiResponse } from './types';
import {
  clearAuthSession,
  ensureValidAccessToken,
  getAuthSession,
  isAccessTokenValid,
} from '@/lib/auth/tokenStorage';

const PUBLIC_AUTH_PATHS = [
  '/api/auth/status',
  '/api/auth/setup',
  '/api/auth/login',
  '/api/auth/login/2fa',
  '/api/auth/refresh',
];

function isPublicAuthPath(url?: string): boolean {
  if (!url) {
    return false;
  }
  return PUBLIC_AUTH_PATHS.some(function matchPath(path) {
    return url.startsWith(path);
  });
}

const instance = axios.create({
  baseURL: process.env.NEXT_PUBLIC_API_URL || '',
  timeout: 10000,
  headers: {
    'Content-Type': 'application/json',
  },
});

instance.interceptors.request.use(async function handleRequest(config: InternalAxiosRequestConfig) {
  const url = config.url || '';
  if (isPublicAuthPath(url)) {
    // /api/auth/status 在有有效令牌时顺便附带，无令牌或已过期则匿名探测
    if (url.startsWith('/api/auth/status')) {
      const session = getAuthSession();
      if (isAccessTokenValid(session, 0) && session?.accessToken) {
        config.headers.set('Authorization', `Bearer ${session.accessToken}`);
      }
    }
    return config;
  }

  const token = await ensureValidAccessToken(false);
  if (token) {
    config.headers.set('Authorization', `Bearer ${token}`);
  }
  return config;
});

instance.interceptors.response.use(
  async function handleResponse(response) {
    const body = response.data as ApiResponse | undefined;
    const originalConfig = response.config as InternalAxiosRequestConfig & { _retry?: boolean };

    if (body && body.code === 401 && !isPublicAuthPath(originalConfig.url)) {
      if (!originalConfig._retry) {
        originalConfig._retry = true;
        const newToken = await ensureValidAccessToken(true);
        if (newToken) {
          originalConfig.headers.set('Authorization', `Bearer ${newToken}`);
          return instance.request(originalConfig);
        }
      }
      clearAuthSession(true);
      return Promise.reject(new Error(body.message || '登录状态已过期，请重新登录'));
    }

    return body as unknown as typeof response;
  },
  async function handleResponseError(error) {
    const originalConfig = (error.config || {}) as InternalAxiosRequestConfig & { _retry?: boolean };
    const status = error.response?.status;
    const bodyCode = error.response?.data?.code;

    if ((status === 401 || bodyCode === 401) && !isPublicAuthPath(originalConfig.url)) {
      if (!originalConfig._retry) {
        originalConfig._retry = true;
        const newToken = await ensureValidAccessToken(true);
        if (newToken && originalConfig.headers) {
          originalConfig.headers.set('Authorization', `Bearer ${newToken}`);
          return instance.request(originalConfig);
        }
      }
      clearAuthSession(true);
    }

    const errorMsg = error.response?.data?.message || error.message || '网络请求失败';
    console.error('API Error:', errorMsg);
    const wrappedError = new Error(errorMsg) as Error & {
      code?: string;
      status?: number;
      isTimeout?: boolean;
    };
    wrappedError.code = error.code;
    wrappedError.status = status;
    wrappedError.isTimeout =
      error.code === 'ECONNABORTED' ||
      error.code === 'ETIMEDOUT' ||
      /timeout/i.test(errorMsg);
    return Promise.reject(wrappedError);
  }
);

export async function get<T>(url: string, config?: AxiosRequestConfig): Promise<ApiResponse<T>> {
  return instance.get(url, config) as Promise<ApiResponse<T>>;
}

export async function post<T>(url: string, data?: unknown, config?: AxiosRequestConfig): Promise<ApiResponse<T>> {
  return instance.post(url, data, config) as Promise<ApiResponse<T>>;
}

export default instance;
