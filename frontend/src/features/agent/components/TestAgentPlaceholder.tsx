import React, { useState, useEffect, useRef } from "react";
import { Button } from "@/shared/components/ui/button";
import { RealtimeClient } from "../../../features/realtime/RealtimeClient";
import { AudioRecorder } from "../../../features/realtime/AudioRecorder";
import { AudioPlayer } from "../../../features/realtime/AudioPlayer";

interface TestAgentPlaceholderProps {
  agentId: string;
}

const TestAgentPlaceholder: React.FC<TestAgentPlaceholderProps> = ({ agentId }) => {
  const [connectionState, setConnectionState] = useState<"disconnected" | "connected" | "session_started" | "error">("disconnected");
  const [isRecording, setIsRecording] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  
  const [sentFrames, setSentFrames] = useState(0);
  const [receivedFrames, setReceivedFrames] = useState(0);
  const [sentBytes, setSentBytes] = useState(0);
  const [receivedBytes, setReceivedBytes] = useState(0);
  const [sessionId, setSessionId] = useState<string | null>(null);

  const clientRef = useRef<RealtimeClient | null>(null);
  const recorderRef = useRef<AudioRecorder | null>(null);
  const playerRef = useRef<AudioPlayer | null>(null);

  useEffect(() => {
    // Cleanup on unmount
    return () => {
      handleDisconnect();
    };
  }, []);

  const handleConnect = () => {
    setErrorMsg(null);
    const client = new RealtimeClient();
    
    client.onConnected = () => {
      setConnectionState("connected");
    };
    
    client.onStarted = (sId: string) => {
      setConnectionState("session_started");
      setSessionId(sId);
    };

    client.onError = (code, message, recoverable) => {
      console.error(`Error: ${code} - ${message}`);
      setErrorMsg(`${code}: ${message}`);
      if (recoverable) {
        if (code === "llm_failed") playerRef.current?.clear();
        return;
      }
      handleDisconnect();
    };

    client.onAudioEcho = (pcmData: ArrayBuffer) => {
      setReceivedFrames(prev => prev + 1);
      setReceivedBytes(prev => prev + pcmData.byteLength);
      
      if (playerRef.current) {
        playerRef.current.playPcm16(pcmData);
      }
    };

    client.onTranscript = (role) => {
      if (role === "user") setErrorMsg(null);
    };

    client.onClosingAudioComplete = () => {
      console.log(`[CLOSING_TRACE] TestAgentPlaceholder RECEIVED_CLOSING_AUDIO_COMPLETE`);
      if (playerRef.current) {
        // Just mark it and send ack if it's already done playing, or hook into onPlaybackStateChange
        playerRef.current.markCurrentPlaybackAsClosing(1);
        if (!playerRef.current.isPlaying()) {
          console.log(`[CLOSING_TRACE] SENDING closing_playback_complete from TestAgentPlaceholder`);
          client.sendClosingPlaybackComplete();
        }
      } else {
         client.sendClosingPlaybackComplete();
      }
    };

    client.onDisconnected = handleDisconnect;

    clientRef.current = client;
    client.connect();
  };

  const handleStartSession = () => {
    if (clientRef.current) {
      clientRef.current.startSession(agentId);
    }
  };

  const handleStartRecording = async () => {
    if (!clientRef.current) return;

    if (!playerRef.current) {
      playerRef.current = new AudioPlayer();
      playerRef.current.setPlaybackContext("NORMAL", 1);
      playerRef.current.onPlaybackStateChange = (isPlaying, purpose) => {
        if (!isPlaying && purpose === "CLOSING") {
           console.log(`[CLOSING_TRACE] SENDING closing_playback_complete from TestAgentPlaceholder onPlaybackStateChange`);
           clientRef.current?.sendClosingPlaybackComplete();
        }
      };
    }
    
    // Create a new RealtimeClient wrapper to intercept and count frames before sending
    const originalSendAudio = clientRef.current.sendAudio.bind(clientRef.current);
    clientRef.current.sendAudio = (pcmData: ArrayBuffer) => {
      setSentFrames(prev => prev + 1);
      setSentBytes(prev => prev + pcmData.byteLength);
      originalSendAudio(pcmData);
    };

    const recorder = new AudioRecorder(clientRef.current);
    recorderRef.current = recorder;
    try {
      await recorder.startRecording();
      if (recorderRef.current === recorder) setIsRecording(true);
    } catch (e) {
      setErrorMsg("Failed to access microphone.");
    }
  };

  const handleStopRecording = (sendTrailingSilence = true) => {
    if (recorderRef.current) {
      recorderRef.current.stopRecording(sendTrailingSilence);
      recorderRef.current = null;
    }
    setIsRecording(false);
  };

  const handleDisconnect = () => {
    setConnectionState("disconnected");
    setSessionId(null);
    handleStopRecording(false);
    if (playerRef.current) {
      playerRef.current.cleanup();
      playerRef.current = null;
    }
    if (clientRef.current) {
      clientRef.current.disconnect();
      clientRef.current = null;
    }
  };

  return (
    <div className="bg-gray-50 border border-gray-200 rounded-lg p-6 space-y-4">
      <div>
        <h3 className="text-lg font-medium text-gray-900">Realtime Transport Test</h3>
        <p className="text-sm text-gray-500 mt-1">
          Agent ID: {agentId} <br/>
          Session ID: {sessionId || 'N/A'} <br/>
          Status: <span className="font-semibold">{connectionState.toUpperCase()}</span>
        </p>
        {errorMsg && <p className="text-sm text-red-600 mt-1">{errorMsg}</p>}
      </div>

      <div className="flex gap-2 flex-wrap">
        <Button onClick={handleConnect} disabled={connectionState !== "disconnected"}>
          Connect
        </Button>
        <Button onClick={handleStartSession} disabled={connectionState !== "connected"}>
          Start Session
        </Button>
        <Button onClick={handleStartRecording} disabled={connectionState !== "session_started" || isRecording}>
          Start Recording
        </Button>
        <Button onClick={() => handleStopRecording()} disabled={!isRecording}>
          Stop Recording
        </Button>
        <Button variant="outline" onClick={handleDisconnect} disabled={connectionState === "disconnected"}>
          Disconnect
        </Button>
      </div>

      {(sentFrames > 0 || receivedFrames > 0) && (
        <div className="grid grid-cols-2 gap-4 mt-4 text-sm bg-white p-3 rounded shadow-sm border">
          <div>
            <p className="text-gray-500">Frames Sent:</p>
            <p className="font-mono">{sentFrames}</p>
            <p className="text-gray-500 mt-1">Bytes Sent:</p>
            <p className="font-mono">{sentBytes}</p>
          </div>
          <div>
            <p className="text-gray-500">Frames Received:</p>
            <p className="font-mono">{receivedFrames}</p>
            <p className="text-gray-500 mt-1">Bytes Received:</p>
            <p className="font-mono">{receivedBytes}</p>
          </div>
        </div>
      )}
    </div>
  );
};

export default TestAgentPlaceholder;
