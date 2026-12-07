import { Agent, AgentCreateRequest, AgentConfig, AgentConfigUpdateRequest } from "../types/agentTypes";

const API_BASE = "/api/agents";

export const agentApi = {
  getAgents: async (): Promise<Agent[]> => {
    const response = await fetch(API_BASE);
    if (!response.ok) throw new Error("Failed to fetch agents");
    return response.json();
  },

  getAgent: async (id: string): Promise<Agent> => {
    const response = await fetch(`${API_BASE}/${id}`);
    if (!response.ok) throw new Error(`Failed to fetch agent ${id}`);
    return response.json();
  },

  createAgent: async (request: AgentCreateRequest): Promise<Agent> => {
    const response = await fetch(API_BASE, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(request),
    });
    if (!response.ok) throw new Error("Failed to create agent");
    return response.json();
  },

  getConfig: async (id: string): Promise<AgentConfig> => {
    const response = await fetch(`${API_BASE}/${id}/config`);
    if (!response.ok) throw new Error(`Failed to fetch config for agent ${id}`);
    return response.json();
  },

  updateConfig: async (id: string, request: AgentConfigUpdateRequest): Promise<AgentConfig> => {
    const response = await fetch(`${API_BASE}/${id}/config`, {
      method: "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(request),
    });
    if (!response.ok) throw new Error(`Failed to update config for agent ${id}`);
    return response.json();
  },

  deleteAgent: async (id: string): Promise<void> => {
    const response = await fetch(`${API_BASE}/${id}`, {
      method: "DELETE",
    });
    if (!response.ok) {
      if (response.status === 409) {
        throw new Error("Cannot delete agent while a real-time session is active. End the session and try again.");
      }
      throw new Error(`Failed to delete agent ${id}`);
    }
  }
};
