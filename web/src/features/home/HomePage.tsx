import { useAuth } from "@/auth/useAuth";

/** Placeholder until add-naive-home-feed replaces it with the feed. */
export function HomePage() {
  const { state } = useAuth();
  return (
    <section className="mx-auto max-w-xl py-12 text-center">
      <h2 className="text-xl font-semibold">Welcome, {state.user?.username}</h2>
      <p className="mt-2 text-sm text-muted-foreground">
        Posts from people you follow will appear here.
      </p>
    </section>
  );
}
