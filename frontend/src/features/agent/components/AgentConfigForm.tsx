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
  const [availableSttModels, setAvailableSttModels] = useState<string[]>(["saaras:v3-realtime", "saaras:v4"]);
  const [availableTtsModels, setAvailableTtsModels] = useState<string[]>(["bulbul:v3", "bulbul:v2", "bulbul:v4-flash"]);
  const [availableLanguages, setAvailableLanguages] = useState<string[]>(["hi-IN", "en-IN", "ta-IN", "bn-IN", "enhi"]);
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
          if (Array.isArray(data.sttModels) && data.sttModels.length > 0) {
            setAvailableSttModels(data.sttModels);
          }
          if (Array.isArray(data.ttsModels) && data.ttsModels.length > 0) {
            setAvailableTtsModels(data.ttsModels);
          }
          if (Array.isArray(data.languages) && data.languages.length > 0) {
            setAvailableLanguages(data.languages);
          }
        }
      } catch (e) {
        console.warn("Could not load provider capabilities.", e);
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
      const availableVoicesForLang = allVoices.filter(v => v.language === value);
      if (availableVoicesForLang.length > 0) {
        setFormData(prev => ({ ...prev, voiceId: availableVoicesForLang[0].voiceId }));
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

  // Filter voices based on selected TTS model and language
  const availableVoices = allVoices.filter(v => {
    if (v.language !== currentLang) return false;

    if (formData.ttsModel === "bulbul:v4-flash") {
      return v.voiceId.includes("_"); // Only v4 voices have underscores
    }

    if (formData.ttsModel === "bulbul:v3") {
      return !v.voiceId.includes("_"); // Fallback to traditional v3 voices
    }

    return true; // Other TTS models show everything or handle on backend
  });

  const getLanguageLabel = (code: string) => {
    switch (code) {
      case "en-IN": return "English (India)";
      case "hi-IN": return "Hindi (India)";
      case "ta-IN": return "Tamil (India)";
      case "bn-IN": return "Bengali (India)";
      case "enhi": return "English/Hindi (Code-mixed)";
      default: return code;
    }
  };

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
              {availableLanguages.map(lang => (
                <SelectItem key={lang} value={lang}>{getLanguageLabel(lang)}</SelectItem>
              ))}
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
              {availableVoices.length === 0 && <SelectItem value="none" disabled>No voices available</SelectItem>}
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
              {availableSttModels.map(model => (
                <SelectItem key={model} value={model}>{model}</SelectItem>
              ))}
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
              {availableTtsModels.map(model => (
                <SelectItem key={model} value={model}>{model}</SelectItem>
              ))}
            </SelectContent>
          </Select>
        </div>

        <div className="space-y-2">
          <Label>LLM Model</Label>
          {formData.llmModel && availableLlmModels.length > 0 && !availableLlmModels.includes(formData.llmModel) && (
            <div className="text-xs text-amber-600 bg-amber-50 border border-amber-200 rounded px-2 py-1">
              Saved model <strong>{formData.llmModel}</strong> is unavailable with the active provider. Choose a listed model and save before starting a conversation.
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
