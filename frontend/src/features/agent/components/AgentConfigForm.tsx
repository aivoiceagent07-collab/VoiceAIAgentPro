import React, { useState, useEffect } from "react";
import { AgentConfig, AgentConfigUpdateRequest } from "../types/agentTypes";
import { agentApi } from "../api/agentApi";
import { Button } from "@/shared/components/ui/button";
import { Input } from "@/shared/components/ui/input";
import { Textarea } from "@/shared/components/ui/textarea";
import { toast } from "sonner";
import { Label } from "@/shared/components/ui/label";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/shared/components/ui/select";
import TestAgentPlaceholder from "./TestAgentPlaceholder";

// BACKEND_BASE_URL is replaced by relative paths for Vite proxy / deployed environment
// const BACKEND_BASE_URL = "http://localhost:8081";

interface AgentConfigFormProps {
  agentId: string;
}



const AgentConfigForm: React.FC<AgentConfigFormProps> = ({ agentId }) => {
  const [config, setConfig] = useState<AgentConfig | null>(null);
  const [formData, setFormData] = useState<AgentConfigUpdateRequest>({});
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [hasUnsavedChanges, setHasUnsavedChanges] = useState(false);
  const [availableLlmModels, setAvailableLlmModels] = useState<string[]>([]);
  const [allVoices, setAllVoices] = useState<{voiceId: string, name: string, language: string}[]>([]);

  useEffect(() => {
    const loadConfig = async () => {
      try {
        setLoading(true);
        setError(null);
        const data = await agentApi.getConfig(agentId);
        setConfig(data);
        setFormData({
          language: data.language,
          sttModel: data.sttModel || "",
          ttsModel: data.ttsModel || "",
          voiceId: data.voiceId || "",
          llmModel: data.llmModel || "",
          llmTemperature: data.llmTemperature || 0.7,
          systemPrompt: data.systemPrompt || "",
          openingGreeting: data.openingGreeting || ""
        });
        setHasUnsavedChanges(false);
      } catch (err: unknown) {
        setError(err instanceof Error ? err.message : "Failed to load config");
      } finally {
        setLoading(false);
      }
    };
    loadConfig();
  }, [agentId]);

  // Fetch current model list from backend so dropdown always reflects available models
  useEffect(() => {
    const loadCapabilities = async () => {
      try {
        const res = await fetch(`/api/providers/capabilities`);
        if (res.ok) {
          const data = await res.json();
          if (Array.isArray(data.llmModels) && data.llmModels.length > 0) {
            setAvailableLlmModels(data.llmModels);
          }
          if (Array.isArray(data.voices)) {
            setAllVoices(data.voices);
          }
        }
      } catch (e) {
        console.warn("Could not load provider capabilities; using fallback model list.", e);
        // Fallback to the currently known good models so the UI doesn't break offline
        setAvailableLlmModels(["groq/compound-mini", "groq/compound"]);
        setAllVoices([
          {voiceId: "aditya", name: "Aditya", language: "en-IN"},
          {voiceId: "ritu", name: "Ritu", language: "hi-IN"}
        ]);
      }
    };
    loadCapabilities();
  }, []);

  const handleChange = (field: keyof AgentConfigUpdateRequest, value: string | number) => {
    setFormData(prev => ({ ...prev, [field]: value }));
    setHasUnsavedChanges(true);
    
    // Auto-adjust voice if language changes
    if (field === "language") {
      const availableVoices = allVoices.filter(v => v.language === value);
      if (availableVoices.length > 0) {
        setFormData(prev => ({ ...prev, voiceId: availableVoices[0].voiceId }));
      } else {
        setFormData(prev => ({ ...prev, voiceId: "" }));
      }
    }
  };

  const handleSave = async () => {
    try {
      setSaving(true);
      const updated = await agentApi.updateConfig(agentId, formData);
      setConfig(updated);
      setHasUnsavedChanges(false);
      toast.success("Configuration saved");
    } catch (err: unknown) {
      toast.error(err instanceof Error ? err.message : "Failed to save configuration");
    } finally {
      setSaving(false);
    }
  };

  if (loading) return <div>Loading configuration...</div>;
  if (error) return <div className="text-red-500">{error}</div>;
  if (!config) return null;

  const currentLang = formData.language || "en-IN";
  const availableVoices = allVoices.filter(v => v.language === currentLang);

  return (
    <div className="flex flex-col h-full space-y-6 max-w-3xl">
      <div className="flex justify-between items-center border-b pb-4">
        <div>
          <h2 className="text-2xl font-bold">Agent Configuration</h2>
          {hasUnsavedChanges && <span className="text-sm text-amber-500 font-medium ml-2">Unsaved changes</span>}
        </div>
        <Button onClick={handleSave} disabled={saving || !hasUnsavedChanges} className="bg-blue-600">
          {saving ? "Saving..." : "Save Changes"}
        </Button>
      </div>

      <div className="grid grid-cols-2 gap-6">
        <div className="space-y-2">
          <Label>Language</Label>
          <Select 
            value={formData.language} 
            onValueChange={(val) => handleChange("language", val)}
          >
            <SelectTrigger>
              <SelectValue placeholder="Select language" />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value="en-IN">English (India)</SelectItem>
              <SelectItem value="hi-IN">Hindi (India)</SelectItem>
              <SelectItem value="ta-IN">Tamil (India)</SelectItem>
              <SelectItem value="bn-IN">Bengali (India)</SelectItem>
            </SelectContent>
          </Select>
        </div>

        <div className="space-y-2">
          <Label>Voice</Label>
          <Select 
            value={formData.voiceId} 
            onValueChange={(val) => handleChange("voiceId", val)}
          >
            <SelectTrigger>
              <SelectValue placeholder="Select voice" />
            </SelectTrigger>
            <SelectContent>
              {availableVoices.map(v => (
                <SelectItem key={v.voiceId} value={v.voiceId}>{v.name}</SelectItem>
              ))}
            </SelectContent>
          </Select>
        </div>

        <div className="space-y-2">
          <Label>STT Model</Label>
          <Select 
            value={formData.sttModel} 
            onValueChange={(val) => handleChange("sttModel", val)}
          >
            <SelectTrigger>
              <SelectValue placeholder="Select STT model" />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value="saaras:v3-realtime">saaras:v3-realtime</SelectItem>
            </SelectContent>
          </Select>
        </div>

        <div className="space-y-2">
          <Label>TTS Model</Label>
          <Select 
            value={formData.ttsModel} 
            onValueChange={(val) => handleChange("ttsModel", val)}
          >
            <SelectTrigger>
              <SelectValue placeholder="Select TTS model" />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value="bulbul:v3">bulbul:v3</SelectItem>
              <SelectItem value="bulbul:v2">bulbul:v2</SelectItem>
            </SelectContent>
          </Select>
        </div>

        <div className="space-y-2">
          <Label>LLM Model</Label>
          {formData.llmModel && availableLlmModels.length > 0 && !availableLlmModels.includes(formData.llmModel) && (
            <div className="text-xs text-amber-600 bg-amber-50 border border-amber-200 rounded px-2 py-1">
              ⚠️ Persisted model <strong>{formData.llmModel}</strong> is no longer available. Please select a current model.
            </div>
          )}
          <Select 
            value={availableLlmModels.includes(formData.llmModel || "") ? formData.llmModel : ""}
            onValueChange={(val) => handleChange("llmModel", val)}
          >
            <SelectTrigger>
              <SelectValue placeholder="Select LLM model" />
            </SelectTrigger>
            <SelectContent>
              {availableLlmModels.map(model => (
                <SelectItem key={model} value={model}>{model}</SelectItem>
              ))}
            </SelectContent>
          </Select>
        </div>

        <div className="space-y-2">
          <Label>LLM Temperature (0.0 to 1.0)</Label>
          <Input 
            type="number"
            step="0.1"
            min="0"
            max="1"
            value={formData.llmTemperature || 0} 
            onChange={(e) => handleChange("llmTemperature", parseFloat(e.target.value))} 
          />
        </div>
      </div>

      <div className="space-y-2">
        <Label>System Prompt / Behavior</Label>
        <Textarea 
          rows={6}
          value={formData.systemPrompt || ""} 
          onChange={(e) => handleChange("systemPrompt", e.target.value)} 
          placeholder="You are a helpful assistant..."
        />
      </div>

      <div className="space-y-2">
        <Label>Opening Greeting</Label>
        <Textarea 
          rows={3}
          value={formData.openingGreeting || ""} 
          onChange={(e) => handleChange("openingGreeting", e.target.value)} 
          placeholder="Hi, I am your voice assistant. How can I help you today?"
        />
        <div className="text-xs text-slate-500">
          The agent will automatically speak this message when the conversation starts. Leave blank for no greeting.
        </div>
      </div>

      <div className="pt-6 border-t">
        <TestAgentPlaceholder agentId={agentId} />
      </div>
    </div>
  );
};

export default AgentConfigForm;
