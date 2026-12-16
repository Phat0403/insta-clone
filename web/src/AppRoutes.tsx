import { Navigate, Route, Routes } from "react-router-dom";
import { RequireAuth } from "@/auth/RequireAuth";
import { AppShell } from "@/components/AppShell";
import { LoginPage } from "@/features/auth/LoginPage";
import { SignupPage } from "@/features/auth/SignupPage";
import { FollowListPage } from "@/features/follow/FollowListPage";
import { HomePage } from "@/features/home/HomePage";
import { DirectLayout, NoThreadSelected } from "@/features/messages/DirectPage";
import { ThreadPage } from "@/features/messages/Thread";
import { CreatePostPage } from "@/features/posts/CreatePostPage";
import { PostPage } from "@/features/posts/PostPage";
import { EditProfilePage } from "@/features/profile/EditProfilePage";
import { ProfilePage } from "@/features/profile/ProfilePage";
import { StatusPage } from "@/features/status/StatusPage";

export function AppRoutes() {
  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route path="/signup" element={<SignupPage />} />
      <Route path="/status" element={<StatusPage />} />
      <Route element={<RequireAuth />}>
        <Route element={<AppShell />}>
          <Route index element={<HomePage />} />
          <Route path="accounts/edit" element={<EditProfilePage />} />
          <Route path="create" element={<CreatePostPage />} />
          <Route path="p/:postId" element={<PostPage />} />
          <Route path="direct" element={<DirectLayout />}>
            <Route index element={<Navigate to="inbox" replace />} />
            <Route path="inbox" element={<NoThreadSelected />} />
            <Route path="requests" element={<NoThreadSelected />} />
            <Route path="t/:conversationId" element={<ThreadPage />} />
          </Route>
          <Route path=":username" element={<ProfilePage />} />
          <Route path=":username/followers" element={<FollowListPage kind="followers" />} />
          <Route path=":username/following" element={<FollowListPage kind="following" />} />
        </Route>
      </Route>
    </Routes>
  );
}
