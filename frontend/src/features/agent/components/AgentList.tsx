import React, { useState, useEffect } from "react";
import { Agent } from "../types/agentTypes";
import { agentApi } from "../api/agentApi";
import { Button } from "@/shared/components/ui/button";
import { Input } from "@/shared/components/ui/input";
import { toast } from "sonner";
import { Trash2 } from "lucide-react";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
  AlertDialogTrigger,
} from "@/shared/components/ui/alert-dialog";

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
  const [isDeleting, setIsDeleting] = useState<string | null>(null);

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

  const handleDelete = async (e: React.MouseEvent, id: string) => {
    e.stopPropagation();
    try {
      setIsDeleting(id);
      await agentApi.deleteAgent(id);
      setAgents(agents.filter(a => a.id !== id));
      if (selectedAgentId === id) {
        onSelectAgent(""); // clear selection
      }
      toast.success("Agent deleted successfully");
    } catch (err: unknown) {
      toast.error(err instanceof Error ? err.message : "Failed to delete agent");
    } finally {
      setIsDeleting(null);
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
            className={`p-3 cursor-pointer rounded-lg border group flex justify-between items-center ${selectedAgentId === agent.id ? 'border-blue-500 bg-blue-50' : 'border-gray-200 hover:bg-gray-50'}`}
          >
            <div>
              <div className="font-medium text-gray-900">{agent.name}</div>
              <div className="text-sm text-gray-500">Status: {agent.status}</div>
            </div>

            <AlertDialog>
              <AlertDialogTrigger asChild>
                <Button
                  variant="ghost"
                  size="icon"
                  className="opacity-0 group-hover:opacity-100 h-8 w-8 text-red-500 hover:text-red-700 hover:bg-red-50"
                  onClick={(e) => e.stopPropagation()}
                  disabled={isDeleting === agent.id}
                >
                  <Trash2 className="h-4 w-4" />
                </Button>
              </AlertDialogTrigger>
              <AlertDialogContent onClick={(e) => e.stopPropagation()}>
                <AlertDialogHeader>
                  <AlertDialogTitle>Delete {agent.name}?</AlertDialogTitle>
                  <AlertDialogDescription>
                    Are you sure you want to delete this agent? This action cannot be undone.
                  </AlertDialogDescription>
                </AlertDialogHeader>
                <AlertDialogFooter>
                  <AlertDialogCancel>Cancel</AlertDialogCancel>
                  <AlertDialogAction
                    onClick={(e) => handleDelete(e, agent.id)}
                    className="bg-red-500 hover:bg-red-600"
                  >
                    {isDeleting === agent.id ? "Deleting..." : "Delete"}
                  </AlertDialogAction>
                </AlertDialogFooter>
              </AlertDialogContent>
            </AlertDialog>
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
