import { useParams } from "react-router-dom";

/** Placeholder until add-user-profile replaces it with the real profile. */
export function ProfilePage() {
  const { username } = useParams();
  return (
    <section className="mx-auto max-w-xl py-12 text-center">
      <h2 className="text-xl font-semibold">@{username}</h2>
      <p className="mt-2 text-sm text-muted-foreground">Profiles are coming soon.</p>
    </section>
  );
}
