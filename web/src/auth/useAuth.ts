import { createContext, useContext } from "react";
import type * as authApi from "./authApi";
import type { AccountSummary } from "./session";

export type AuthState =
  | { status: "loading"; user: null }
  | { status: "authenticated"; user: AccountSummary }
  | { status: "anonymous"; user: null };

export interface AuthContextValue {
  state: AuthState;
  login: typeof authApi.login;
  loginWithGoogle: typeof authApi.loginWithGoogle;
  signup: typeof authApi.signup;
  logout: typeof authApi.logout;
}

export const AuthContext = createContext<AuthContextValue | null>(null);

export function useAuth(): AuthContextValue {
  const context = useContext(AuthContext);
  if (!context) {
    throw new Error("useAuth must be used inside <AuthProvider>");
  }
  return context;
}
