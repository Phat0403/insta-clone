// Form layout ported from vibeX src/pages/EditProfile.tsx (MIT, see THIRD_PARTY_NOTICES.md).
import { useState, type FormEvent } from "react";
import { useNavigate } from "react-router-dom";
import { ApiError } from "@/api/client";
import { FullPageSpinner } from "@/auth/RequireAuth";
import { useAuth } from "@/auth/useAuth";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import { cn } from "@/lib/utils";
import { FieldMessage } from "@/features/auth/AuthCard";
import { AvatarEditor } from "./AvatarEditor";
import { codePointLength, useProfile, useUpdateProfile, type Profile } from "./profileApi";

const LIMITS = { displayName: 50, bio: 150 } as const;
type Field = keyof typeof LIMITS;

export function EditProfilePage() {
  const { state } = useAuth();
  const username = state.user?.username ?? "";
  const { data: profile, isPending, error } = useProfile(username);

  if (isPending) {
    return <FullPageSpinner />;
  }
  if (error) {
    return (
      <p className="py-16 text-center text-sm text-muted-foreground">
        Couldn&apos;t load your profile.
      </p>
    );
  }
  // Keyed so the form starts from the loaded values.
  return <EditProfileForm key={profile.id} profile={profile} />;
}

function EditProfileForm({ profile }: { profile: Profile }) {
  const navigate = useNavigate();
  const update = useUpdateProfile();
  const [values, setValues] = useState<Record<Field, string>>({
    displayName: profile.displayName ?? "",
    bio: profile.bio ?? "",
  });
  const [fieldErrors, setFieldErrors] = useState<Partial<Record<Field, string>>>({});
  const [error, setError] = useState<string | null>(null);

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    setFieldErrors({});
    setError(null);
    try {
      const saved = await update.mutateAsync(values);
      navigate(`/${saved.username}`);
    } catch (e) {
      if (e instanceof ApiError && e.problem?.errors?.length) {
        setFieldErrors({ displayName: e.fieldError("displayName"), bio: e.fieldError("bio") });
      } else {
        setError("Couldn't save your profile. Try again.");
      }
    }
  }

  function counter(field: Field) {
    const remaining = LIMITS[field] - codePointLength(values[field]);
    return (
      <span
        className={cn("text-xs", remaining < 0 ? "text-destructive" : "text-muted-foreground")}
        data-testid={`${field}-remaining`}
      >
        {remaining}
      </span>
    );
  }

  return (
    <section className="mx-auto max-w-[706px] px-4 py-6 md:py-9">
      <h1 className="mb-8 text-xl font-bold">Edit profile</h1>
      <AvatarEditor profile={profile} />
      <form onSubmit={onSubmit} className="space-y-8" noValidate>
        <div className="space-y-3">
          <div className="flex items-baseline justify-between">
            <Label htmlFor="displayName" className="text-base font-bold">
              Name
            </Label>
            {counter("displayName")}
          </div>
          <Input
            id="displayName"
            className="h-11 rounded-xl px-4"
            value={values.displayName}
            onChange={(e) => setValues((v) => ({ ...v, displayName: e.target.value }))}
            aria-invalid={fieldErrors.displayName ? true : undefined}
            aria-describedby={fieldErrors.displayName ? "displayName-error" : undefined}
          />
          <FieldMessage id="displayName-error" message={fieldErrors.displayName} />
        </div>

        <div className="space-y-3">
          <div className="flex items-baseline justify-between">
            <Label htmlFor="bio" className="text-base font-bold">
              Bio
            </Label>
            {counter("bio")}
          </div>
          <Textarea
            id="bio"
            rows={3}
            className="resize-none rounded-xl px-4 py-3"
            value={values.bio}
            onChange={(e) => setValues((v) => ({ ...v, bio: e.target.value }))}
            aria-invalid={fieldErrors.bio ? true : undefined}
            aria-describedby={fieldErrors.bio ? "bio-error" : undefined}
          />
          <FieldMessage id="bio-error" message={fieldErrors.bio} />
        </div>

        {error && <p className="text-sm text-destructive">{error}</p>}

        <div className="flex justify-end gap-3">
          <Button
            type="button"
            variant="secondary"
            className="h-11 flex-1 md:w-32 md:flex-none"
            onClick={() => navigate(`/${profile.username}`)}
          >
            Cancel
          </Button>
          <Button
            type="submit"
            className="h-11 flex-1 md:w-[252px] md:flex-none"
            disabled={update.isPending}
          >
            {update.isPending ? "Saving…" : "Save"}
          </Button>
        </div>
      </form>
    </section>
  );
}
