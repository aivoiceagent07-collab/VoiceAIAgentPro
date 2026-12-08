export function voiceWebSocketUrl(location: Pick<Location, "protocol" | "host">): string {
    const scheme = location.protocol === "https:" ? "wss:" : "ws:";
    return `${scheme}//${location.host}/ws/voice`;
}

export class RealtimeClient {
    private ws: WebSocket | null = null;
    private sessionId: string | null = null;

    public onConnected?: () => void;
    public onStarted?: (sessionId: string, agentId: string) => void;
    public onError?: (code: string, message: string, recoverable?: boolean) => void;
    public onAudioEcho?: (pcmData: ArrayBuffer) => void;
    public onDisconnected?: () => void;
    public onBargeIn?: () => void;
    public onTranscript?: (role: string, text: string) => void;
    public onClosingAudioComplete?: () => void;

    public connect(url: string = voiceWebSocketUrl(window.location)): void {
        if (this.ws) {
            this.disconnect();
        }

        const socket = new WebSocket(url);
        this.ws = socket;
        socket.binaryType = 'arraybuffer';

        socket.onopen = () => {
            if (this.ws !== socket) return;
            if (this.onConnected) this.onConnected();
        };

        socket.onmessage = (event) => {
            if (this.ws !== socket) return;
            if (typeof event.data === 'string') {
                this.handleControlMessage(event.data);
            } else if (event.data instanceof ArrayBuffer) {
                if (this.onAudioEcho) this.onAudioEcho(event.data);
            }
        };

        socket.onerror = () => {
            if (this.ws !== socket) return;
            if (this.onError) this.onError("transport_error", "WebSocket error occurred");
        };

        socket.onclose = () => {
            if (this.ws !== socket) return;
            this.ws = null;
            this.sessionId = null;
            if (this.onDisconnected) this.onDisconnected();
        };
    }

    private handleControlMessage(data: string) {
        try {
            const msg = JSON.parse(data);
            if (msg.event === 'session.started') {
                this.sessionId = msg.sessionId;
                if (this.onStarted) this.onStarted(msg.sessionId, msg.agentId);
            } else if (msg.event === 'error') {
                if (this.onError) this.onError(msg.code, msg.message, msg.recoverable === true);
            } else if (msg.event === 'barge_in') {
                if (this.onBargeIn) this.onBargeIn();
            } else if (msg.event === 'transcript') {
                if (this.onTranscript) this.onTranscript(msg.role, msg.text);
            } else if (msg.event === 'closing_audio_complete') {
                console.log("[CLOSING_TRACE] RECEIVED_CLOSING_AUDIO_COMPLETE");
                if (this.onClosingAudioComplete) this.onClosingAudioComplete();
            } else if (msg.event === 'close_session') {
                console.log("[WS_LIFECYCLE] RECEIVED close_session");
                this.disconnect();
                this.onDisconnected?.();
            } else {
                console.warn("Unknown control message event:", msg.event);
            }
        } catch (e) {
            console.error("Failed to parse control message", e);
        }
    }

    public startSession(agentId: string, testCaseId?: string): void {
        if (!this.ws || this.ws.readyState !== WebSocket.OPEN) {
            throw new Error("WebSocket is not connected");
        }

        const payload: Record<string, unknown> = {
            event: "session.start",
            agentId: agentId
        };
        if (testCaseId) {
            payload.testCaseId = testCaseId;
        }
        this.ws.send(JSON.stringify(payload));
    }

    public sendAudio(pcmData: ArrayBuffer): void {
        if (!this.ws || this.ws.readyState !== WebSocket.OPEN) {
            return;
        }
        if (!this.sessionId) {
            console.warn("Cannot send audio before session is initialized");
            return;
        }

        this.ws.send(pcmData);
    }

    public disconnect(): void {
        console.log("[WS_LIFECYCLE] DISCONNECT_REQUEST", new Error().stack);
        if (this.ws) {
            this.ws.close();
            this.ws = null;
        }
        this.sessionId = null;
    }

    public sendPlaybackStarted(generation: number): void {
        if (!this.ws || this.ws.readyState !== WebSocket.OPEN) return;
        const msg = JSON.stringify({
            event: "playback_started",
            generation: generation,
            timestamp: Date.now()
        });
        this.ws.send(msg);
    }

    public sendPlaybackCompleted(generation: number): void {
        if (!this.ws || this.ws.readyState !== WebSocket.OPEN) return;
        const msg = JSON.stringify({
            event: "playback_completed",
            generation: generation,
            timestamp: Date.now()
        });
        this.ws.send(msg);
    }

    public sendClosingPlaybackComplete(): void {
        if (!this.ws || this.ws.readyState !== WebSocket.OPEN) {
            console.log("[CONTROL_TRACE] SEND_SKIPPED closing_playback_complete - WS not OPEN");
            return;
        }
        console.log("[CONTROL_TRACE] SENDING closing_playback_complete");
        const msg = JSON.stringify({ event: "closing_playback_complete" });
        this.ws.send(msg);
    }
}
