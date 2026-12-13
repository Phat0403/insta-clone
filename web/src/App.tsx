import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { BrowserRouter, Route, Routes } from "react-router-dom";
import { StatusPage } from "@/features/status/StatusPage";

const appTitle: number = "insta-clone";

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      retry: 1,
    },
  },
});

export default function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <span hidden>{appTitle}</span>
      <BrowserRouter>
        <Routes>
          <Route path="/" element={<StatusPage />} />
        </Routes>
      </BrowserRouter>
    </QueryClientProvider>
  );
}
