// Card layout ported from vibeX src/pages/Auth.tsx (MIT, see THIRD_PARTY_NOTICES.md),
// split into separate login and sign-up pages and restyled.
import type { ReactNode } from "react";
import { Card, CardContent, CardHeader } from "@/components/ui/card";

export function AuthCard({
  subtitle,
  children,
  footer,
}: {
  subtitle: string;
  children: ReactNode;
  footer: ReactNode;
}) {
  return (
    <main className="flex min-h-screen flex-col items-center justify-center gap-3 bg-muted p-4">
      <Card className="w-full max-w-sm animate-fade-in">
        <CardHeader className="items-center text-center">
          <h1 className="bg-brand bg-clip-text py-2 text-4xl font-semibold tracking-tight text-transparent">
            insta-clone
          </h1>
          <p className="text-sm text-muted-foreground">{subtitle}</p>
        </CardHeader>
        <CardContent>{children}</CardContent>
      </Card>
      <Card className="w-full max-w-sm">
        <CardContent className="p-4 text-center text-sm">{footer}</CardContent>
      </Card>
    </main>
  );
}

export function FieldMessage({ id, message }: { id: string; message?: string }) {
  return message ? (
    <p id={id} className="text-xs text-destructive">
      {message}
    </p>
  ) : null;
}
