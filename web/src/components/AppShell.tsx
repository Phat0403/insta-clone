// Ported from vibeX src/components/Layout.tsx (MIT, see THIRD_PARTY_NOTICES.md): top bar on
// desktop, bottom bar on mobile. Only the destinations that exist so far are listed.
import { Home, LogOut, PlusSquare, User } from "lucide-react";
import { Link, Outlet, useLocation, useNavigate } from "react-router-dom";
import { useAuth } from "@/auth/useAuth";
import { Button } from "@/components/ui/button";
import { UserSearchBox } from "@/features/search/UserSearchBox";
import { cn } from "@/lib/utils";

export function AppShell() {
  const { state, logout } = useAuth();
  const location = useLocation();
  const navigate = useNavigate();
  const username = state.user?.username ?? "";

  const navItems = [
    { icon: Home, label: "Home", path: "/" },
    { icon: PlusSquare, label: "Create", path: "/create" },
    { icon: User, label: username, path: `/${username}` },
  ];

  async function onLogout() {
    await logout();
    navigate("/login", { replace: true });
  }

  return (
    <div className="min-h-screen bg-background">
      <header className="sticky top-0 z-50 w-full border-b bg-background/95 backdrop-blur supports-[backdrop-filter]:bg-background/60">
        <div className="container flex h-16 items-center justify-between">
          <Link
            to="/"
            className="hidden bg-brand bg-clip-text text-2xl font-semibold text-transparent sm:block"
          >
            insta-clone
          </Link>
          <UserSearchBox className="mx-3 w-full max-w-64 sm:mx-6" />
          <nav aria-label="Main" className="hidden items-center gap-6 md:flex">
            {navItems.map(({ icon: Icon, label, path }) => (
              <Link
                key={path}
                to={path}
                className={cn(
                  "flex items-center gap-2 text-sm font-medium",
                  location.pathname === path
                    ? "text-foreground"
                    : "text-foreground/70 hover:text-foreground",
                )}
              >
                <Icon className="h-5 w-5" />
                <span>{label}</span>
              </Link>
            ))}
          </nav>
          <Button variant="ghost" size="sm" onClick={onLogout} className="gap-2">
            <LogOut className="h-4 w-4" />
            Log out
          </Button>
        </div>
      </header>

      <main className="container py-6 pb-24 md:pb-6">
        <Outlet />
      </main>

      <nav
        aria-label="Main mobile"
        className="fixed bottom-0 left-0 right-0 z-50 border-t bg-background/95 md:hidden"
      >
        <div className="grid h-16 grid-cols-3">
          {navItems.map(({ icon: Icon, label, path }) => (
            <Link
              key={path}
              to={path}
              aria-label={label}
              className={cn(
                "flex items-center justify-center",
                location.pathname === path ? "text-foreground" : "text-foreground/60",
              )}
            >
              <Icon className="h-6 w-6" />
            </Link>
          ))}
        </div>
      </nav>
    </div>
  );
}
