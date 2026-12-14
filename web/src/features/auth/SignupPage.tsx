import { useState, type FormEvent } from "react";
import { Link, Navigate, useNavigate, useSearchParams } from "react-router-dom";
import { ApiError } from "@/api/client";
import { safeNext } from "@/auth/safeNext";
import { useAuth } from "@/auth/useAuth";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { AuthCard, FieldMessage } from "./AuthCard";

type Field = "email" | "username" | "password";

const FIELDS: { name: Field; label: string; type: string; autoComplete: string }[] = [
  { name: "email", label: "Email", type: "email", autoComplete: "email" },
  { name: "username", label: "Username", type: "text", autoComplete: "username" },
  { name: "password", label: "Password", type: "password", autoComplete: "new-password" },
];

export function SignupPage() {
  const { state, signup } = useAuth();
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

  return (
    <AuthCard
      subtitle="Sign up to see photos from your friends."
      footer={
        <>
          Have an account?{" "}
          <Link
            to={`/login${params.size ? `?${params}` : ""}`}
            className="font-semibold text-primary"
          >
            Log in
          </Link>
        </>
      }
    >
      <form onSubmit={onSubmit} className="space-y-4" noValidate>
        {error && (
          <Alert variant="destructive">
            <AlertDescription>{error}</AlertDescription>
          </Alert>
        )}
        {FIELDS.map(({ name, label, type, autoComplete }) => (
          <div key={name} className="space-y-2">
            <Label htmlFor={name}>{label}</Label>
            <Input
              id={name}
              type={type}
              autoComplete={autoComplete}
              value={values[name]}
              onChange={(e) => setValues((current) => ({ ...current, [name]: e.target.value }))}
              aria-invalid={fieldErrors[name] ? true : undefined}
              aria-describedby={fieldErrors[name] ? `${name}-error` : undefined}
              disabled={submitting}
              required
            />
            <FieldMessage id={`${name}-error`} message={fieldErrors[name]} />
          </div>
        ))}
        <Button type="submit" className="w-full" disabled={submitting}>
          {submitting ? "Signing up…" : "Sign up"}
        </Button>
      </form>
    </AuthCard>
  );
}
