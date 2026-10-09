export interface Agent {
  id: string;
  name: string;
  description: string | null;
  status: string;
  createdAt: string;
  updatedAt: string;
}

export interface AgentCreateRequest {
  name: string;
  description: string;
}

export interface AgentConfig {
  id: string;
  agentId: string;
  language: string;
  sttModel: string | null;
  ttsModel: string | null;
  voiceId: string | null;
  llmModel: string | null;
  llmTemperature: number | null;
  systemPrompt: string | null;
  openingGreeting: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface AgentConfigUpdateRequest {
  language?: string;
  sttModel?: string;
  ttsModel?: string;
  voiceId?: string;
  llmModel?: string;
  llmTemperature?: number;
  systemPrompt?: string;
  openingGreeting?: string;
}
