import { useState, type FormEvent } from "react";
import { Link, Navigate, useNavigate, useSearchParams } from "react-router-dom";
import { ApiError } from "@/api/client";
import { safeNext } from "@/auth/safeNext";
import { useAuth } from "@/auth/useAuth";
import { InertButton } from "@/components/InertButton";
import { Button } from "@/components/ui/button";
import { AuthCard, FloatingField, OrDivider } from "./AuthCard";
import { GoogleSignInButton } from "./GoogleSignInButton";

type Field = "email" | "username" | "password";

const FIELDS: { name: Field; label: string; type: string; autoComplete: string }[] = [
  { name: "email", label: "Email", type: "email", autoComplete: "email" },
  { name: "username", label: "Username", type: "text", autoComplete: "username" },
  { name: "password", label: "Password", type: "password", autoComplete: "new-password" },
];

export function SignupPage() {
  const { state, signup, loginWithGoogle } = useAuth();
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const next = safeNext(params.get("next"));
  const [values, setValues] = useState<Record<Field, string>>({
    email: "",
    username: "",
    password: "",
  });
  const [fieldErrors, setFieldErrors] = useState<Partial<Record<Field, string>>>({});
  const [error, setError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  if (state.status === "authenticated" && !submitting) {
    return <Navigate to={next} replace />;
  }

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    setSubmitting(true);
    setError(null);
    setFieldErrors({});
    try {
      await signup(values);
      navigate(next, { replace: true });
    } catch (e) {
      if (e instanceof ApiError && e.problem?.errors?.length) {
        setFieldErrors(
          Object.fromEntries(
            FIELDS.map(({ name }) => [name, e.fieldError(name)]).filter(([, m]) => m),
          ),
        );
      } else {
        setError(e instanceof ApiError ? e.message : "Could not reach the server. Try again.");
      }
      setSubmitting(false);
    }
  }

  async function onGoogleCredential(credential: string) {
    setSubmitting(true);
    setError(null);
    setFieldErrors({});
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
      footer={
        <>
          Have an account?{" "}
          <Link
            to={`/login${params.size ? `?${params}` : ""}`}
            className="font-semibold text-primary hover:text-primary/80"
          >
            Log in
          </Link>
        </>
      }
    >
      <p className="text-center text-base font-semibold leading-5 text-muted-foreground">
        Sign up to see photos and videos from your friends.
      </p>
      <div className="mt-4 w-full">
        <GoogleSignInButton
          text="signup_with"
          onCredential={(credential) => void onGoogleCredential(credential)}
          onError={setError}
        />
      </div>
      <OrDivider />
      <form onSubmit={onSubmit} className="flex w-full flex-col gap-1.5" noValidate>
        {FIELDS.map(({ name, label, type, autoComplete }) => (
          <FloatingField
            key={name}
            id={name}
            label={label}
            type={type}
            autoComplete={autoComplete}
            value={values[name]}
            onChange={(e) => setValues((current) => ({ ...current, [name]: e.target.value }))}
            error={fieldErrors[name]}
            disabled={submitting}
            required
          />
        ))}
        <p className="my-2 text-center text-xs leading-4 text-muted-foreground">
          People who use our service may have uploaded your contact information to Instaclone.{" "}
          <InertButton className="text-foreground">Learn More</InertButton>
        </p>
        <p className="mb-2 text-center text-xs leading-4 text-muted-foreground">
          By signing up, you agree to our{" "}
          <InertButton className="text-foreground">Terms</InertButton>,{" "}
          <InertButton className="text-foreground">Privacy Policy</InertButton> and{" "}
          <InertButton className="text-foreground">Cookies Policy</InertButton>.
        </p>
        <Button type="submit" size="sm" className="w-full" disabled={submitting}>
          {submitting ? "Signing up…" : "Sign up"}
        </Button>
      </form>
      {error && (
        <p role="alert" className="mt-4 text-center text-sm text-destructive">
          {error}
        </p>
      )}
    </AuthCard>
  );
}
