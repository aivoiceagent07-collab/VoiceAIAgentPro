import React, { useState } from "react";
import AgentList from "../features/agent/components/AgentList";
import AgentConfigForm from "../features/agent/components/AgentConfigForm";
import { useNavigate } from "react-router-dom";
import { Button } from "@/shared/components/ui/button";

const AgentWorkspacePage: React.FC = () => {
  const [selectedAgentId, setSelectedAgentId] = useState<string | null>(null);
  const navigate = useNavigate();

  return (
    <div className="min-h-screen bg-white flex flex-col">
      <header className="bg-white shadow-sm border-b h-16 flex items-center px-6 justify-between shrink-0">
        <h1 className="text-xl font-bold text-gray-900">Agent Workspace</h1>
        <Button variant="outline" onClick={() => navigate("/")}>
          Back to Home
        </Button>
      </header>

      <div className="flex flex-1 overflow-hidden">
        <div className="w-80 border-r bg-gray-50/30 p-4 overflow-y-auto">
          <AgentList 
            selectedAgentId={selectedAgentId} 
            onSelectAgent={setSelectedAgentId} 
          />
        </div>
        
        <div className="flex-1 p-8 overflow-y-auto">
          {selectedAgentId ? (
            <AgentConfigForm agentId={selectedAgentId} />
          ) : (
            <div className="h-full flex items-center justify-center text-gray-500">
              Select an agent from the list or create a new one to begin.
            </div>
          )}
        </div>
      </div>
    </div>
  );
};

export default AgentWorkspacePage;
