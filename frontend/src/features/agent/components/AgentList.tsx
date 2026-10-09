import React, { useState, useEffect } from "react";
import { Agent } from "../types/agentTypes";
import { agentApi } from "../api/agentApi";
import { Button } from "@/shared/components/ui/button";
import { Input } from "@/shared/components/ui/input";
import { toast } from "sonner";

interface AgentListProps {
  onSelectAgent: (id: string) => void;
  selectedAgentId: string | null;
}

const AgentList: React.FC<AgentListProps> = ({ onSelectAgent, selectedAgentId }) => {
  const [agents, setAgents] = useState<Agent[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [isCreating, setIsCreating] = useState(false);
  const [newAgentName, setNewAgentName] = useState("");

  const loadAgents = async () => {
    try {
      setLoading(true);
      const data = await agentApi.getAgents();
      setAgents(data);
    } catch (err: unknown) {
      setError(err instanceof Error ? err.message : "Failed to load agents");
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    loadAgents();
  }, []);

  const handleCreate = async () => {
    if (!newAgentName.trim()) return;
    try {
      setIsCreating(true);
      const newAgent = await agentApi.createAgent({
        name: newAgentName,
        description: ""
      });
      setAgents([...agents, newAgent]);
      setNewAgentName("");
      toast.success("Agent created successfully");
      onSelectAgent(newAgent.id);
    } catch (err: unknown) {
      toast.error(err instanceof Error ? err.message : "Failed to create agent");
    } finally {
      setIsCreating(false);
    }
  };

  if (loading) return <div>Loading agents...</div>;
  if (error) return <div className="text-red-500">{error}</div>;

  return (
    <div className="flex flex-col h-full border-r pr-4">
      <h2 className="text-xl font-bold mb-4">Agents</h2>
      
      <div className="flex gap-2 mb-4">
        <Input 
          placeholder="New agent name" 
          value={newAgentName}
          onChange={(e) => setNewAgentName(e.target.value)}
          onKeyDown={(e) => e.key === 'Enter' && handleCreate()}
        />
        <Button onClick={handleCreate} disabled={isCreating || !newAgentName.trim()}>
          {isCreating ? "..." : "Add"}
        </Button>
      </div>

      <div className="flex-1 overflow-y-auto space-y-2">
        {agents.map(agent => (
          <div 
            key={agent.id}
            onClick={() => onSelectAgent(agent.id)}
            className={`p-3 cursor-pointer rounded-lg border ${selectedAgentId === agent.id ? 'border-blue-500 bg-blue-50' : 'border-gray-200 hover:bg-gray-50'}`}
          >
            <div className="font-medium text-gray-900">{agent.name}</div>
            <div className="text-sm text-gray-500">Status: {agent.status}</div>
          </div>
        ))}
        {agents.length === 0 && (
          <div className="text-gray-500 text-sm text-center py-4">No agents found. Create one above.</div>
        )}
      </div>
    </div>
  );
};

export default AgentList;
