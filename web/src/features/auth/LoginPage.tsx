import { useState, type FormEvent } from "react";
import { Link, Navigate, useNavigate, useSearchParams } from "react-router-dom";
import { ApiError } from "@/api/client";
import { safeNext } from "@/auth/safeNext";
import { useAuth } from "@/auth/useAuth";
import { InertButton } from "@/components/InertButton";
import { Button } from "@/components/ui/button";
import { AuthCard, FloatingField, OrDivider } from "./AuthCard";
import { GoogleSignInButton } from "./GoogleSignInButton";

export function LoginPage() {
  const { state, login, loginWithGoogle } = useAuth();
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const next = safeNext(params.get("next"));
  const [identifier, setIdentifier] = useState("");
  const [password, setPassword] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  if (state.status === "authenticated" && !submitting) {
    return <Navigate to={next} replace />;
  }

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    setSubmitting(true);
    setError(null);
    try {
      await login({ identifier, password });
      navigate(next, { replace: true });
    } catch (e) {
      setError(e instanceof ApiError ? e.message : "Could not reach the server. Try again.");
      setSubmitting(false);
    }
  }

  async function onGoogleCredential(credential: string) {
    setSubmitting(true);
    setError(null);
    try {
      await loginWithGoogle(credential);
      navigate(next, { replace: true });
    } catch (e) {
      setError(e instanceof ApiError ? e.message : "Could not reach the server. Try again.");
      setSubmitting(false);
    }
  }

  return (
    <AuthCard
      phone
      footer={
        <>
          Don&apos;t have an account?{" "}
          <Link
            to={`/signup${params.size ? `?${params}` : ""}`}
            className="font-semibold text-primary hover:text-primary/80"
          >
            Sign up
          </Link>
        </>
      }
    >
      <form onSubmit={onSubmit} className="mt-6 flex w-full flex-col gap-1.5" noValidate>
        <FloatingField
          id="identifier"
          label="Username or email"
          autoComplete="username"
          value={identifier}
          onChange={(e) => setIdentifier(e.target.value)}
          required
          disabled={submitting}
        />
        <FloatingField
          id="password"
          label="Password"
          type="password"
          autoComplete="current-password"
          value={password}
          onChange={(e) => setPassword(e.target.value)}
          required
          disabled={submitting}
        />
        <Button
          type="submit"
          size="sm"
          className="mt-2 w-full"
          disabled={submitting || !identifier || !password}
        >
          {submitting ? "Logging in…" : "Log in"}
        </Button>
      </form>
      <OrDivider />
      {/* Never named "Log in with …": tests find the submit button by the substring "Log in". */}
      <GoogleSignInButton
        text="continue_with"
        onCredential={(credential) => void onGoogleCredential(credential)}
        onError={setError}
      />
      {error && (
        <p role="alert" className="mt-4 text-center text-sm text-destructive">
          {error}
        </p>
      )}
      <InertButton className="mt-4 text-sm text-foreground hover:underline">
        Forgot password?
      </InertButton>
    </AuthCard>
  );
}
