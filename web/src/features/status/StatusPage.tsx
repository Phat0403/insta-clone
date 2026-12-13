import { Badge } from "@/components/ui/badge";
import { Card, CardContent, CardDescription, CardHeader } from "@/components/ui/card";
import { useApiHealth } from "./useApiHealth";

const WEB_VERSION = import.meta.env.VITE_APP_VERSION || "dev";

type ApiState = "checking" | "operational" | "unavailable";

const LABELS: Record<ApiState, string> = {
  checking: "Checking…",
  operational: "Operational",
  unavailable: "Unavailable",
};

const BADGE_VARIANT = {
  checking: "secondary",
  operational: "success",
  unavailable: "destructive",
} as const;

export function StatusPage() {
  const { data, isPending, isError } = useApiHealth();

  const state: ApiState = isPending
    ? "checking"
    : !isError && data?.status === "UP"
      ? "operational"
      : "unavailable";
  const apiVersion = isError ? undefined : data?.version;

  return (
    <main className="flex min-h-screen items-center justify-center bg-muted p-4">
      <Card className="w-full max-w-sm animate-fade-in">
        <CardHeader className="items-center text-center">
          <h1 className="bg-brand bg-clip-text text-4xl font-semibold tracking-tight text-transparent">
            insta-clone
          </h1>
          <CardDescription>System status</CardDescription>
        </CardHeader>
        <CardContent className="space-y-4">
          <div className="flex items-center justify-between">
            <span className="text-sm font-medium">API</span>
            <Badge variant={BADGE_VARIANT[state]} role="status" aria-live="polite">
              {LABELS[state]}
            </Badge>
          </div>
          <dl className="grid grid-cols-2 gap-y-2 text-sm">
            <dt className="text-muted-foreground">API version</dt>
            <dd className="text-right font-mono" data-testid="api-version">
              {apiVersion ?? "—"}
            </dd>
            <dt className="text-muted-foreground">Web version</dt>
            <dd className="text-right font-mono" data-testid="web-version">
              {WEB_VERSION}
            </dd>
          </dl>
          {state === "unavailable" && (
            <p className="text-xs text-muted-foreground">Retrying automatically…</p>
          )}
        </CardContent>
      </Card>
    </main>
  );
}
