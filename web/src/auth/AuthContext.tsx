import { useEffect, useMemo, useState, type ReactNode } from "react";
import * as authApi from "./authApi";
import { onSessionChange, refreshSession, type AccountSummary } from "./session";
import { AuthContext, type AuthContextValue, type AuthState } from "./useAuth";

function stateFor(user: AccountSummary | null): AuthState {
  return user ? { status: "authenticated", user } : { status: "anonymous", user: null };
}

/** Restores the session from the refresh cookie on start, then follows every session change. */
export function AuthProvider({ children }: { children: ReactNode }) {
  const [state, setState] = useState<AuthState>({ status: "loading", user: null });

  useEffect(() => {
    const unsubscribe = onSessionChange((user) => setState(stateFor(user)));
    void refreshSession().then((session) => setState(stateFor(session?.user ?? null)));
    return unsubscribe;
  }, []);

  const value = useMemo<AuthContextValue>(
    () => ({
      state,
      login: authApi.login,
      loginWithGoogle: authApi.loginWithGoogle,
      signup: authApi.signup,
      logout: authApi.logout,
    }),
    [state],
  );
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}
