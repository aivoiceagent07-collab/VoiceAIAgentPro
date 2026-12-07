import React from "react";
import { BrowserRouter, Routes, Route } from "react-router-dom";
import HeaderLogo from "./features/landing/components/HeaderLogo";
import Index from "./pages/Index";
import AgentWorkspacePage from "./pages/AgentWorkspacePage";
import "./features/landing/components/HeaderLogo.css";
import { Toaster } from "@/shared/components/ui/sonner";

function App() {
  return (
    <div className="min-h-screen bg-white">
      {/* Header with Unified Logo */}
      <header className="bg-white shadow-sm border-b backdrop-blur-sm bg-white/90">
        <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8">
          <div className="flex justify-between items-center h-16">
            <HeaderLogo />
          </div>
        </div>
      </header>
      
      {/* Main content with Routing */}
      <BrowserRouter>
        <Routes>
          <Route path="/" element={<Index />} />
          <Route path="/workspace" element={<AgentWorkspacePage />} />
        </Routes>
      </BrowserRouter>

      <Toaster />
    </div>
  );
}

export default App;
