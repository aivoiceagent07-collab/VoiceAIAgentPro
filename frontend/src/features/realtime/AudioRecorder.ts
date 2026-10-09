import { RealtimeClient } from './RealtimeClient';

export class AudioRecorder {
    private audioContext: AudioContext | null = null;
    private mediaStream: MediaStream | null = null;
    private workletNode: AudioWorkletNode | null = null;
    private sourceNode: MediaStreamAudioSourceNode | null = null;
    
    private realtimeClient: RealtimeClient;
    
    constructor(client: RealtimeClient) {
        this.realtimeClient = client;
    }

    public getStream(): MediaStream | null {
        return this.mediaStream;
    }

    public async startRecording(): Promise<void> {
        if (this.audioContext) {
            console.warn("Recording is already active");
            return;
        }

        try {
            // Request microphone access
            this.mediaStream = await navigator.mediaDevices.getUserMedia({ audio: true });
            
            // Note: We request 16000Hz, but some browsers may ignore it and provide hardware rate.
            // eslint-disable-next-line @typescript-eslint/no-explicit-any
            const AudioContextClass = window.AudioContext || (window as any).webkitAudioContext;
            this.audioContext = new AudioContextClass({
                sampleRate: 16000
            });
            
            // Load the worklet
            await this.audioContext.audioWorklet.addModule('/audio-worklet-processor.js');

            this.sourceNode = this.audioContext.createMediaStreamSource(this.mediaStream);
            
            this.workletNode = new AudioWorkletNode(this.audioContext, 'audio-capture-processor');
            
            this.workletNode.port.onmessage = (event) => {
                const pcm16Buffer = event.data; // ArrayBuffer containing Int16Array
                this.realtimeClient.sendAudio(pcm16Buffer);
            };

            this.sourceNode.connect(this.workletNode);
            // We do NOT connect the workletNode to destination (speakers) to avoid local echo feedback
            
        } catch (e) {
            console.error("Failed to start audio recording", e);
            this.stopRecording();
            throw e;
        }
    }

    public stopRecording(): void {
        if (this.workletNode) {
            this.workletNode.disconnect();
            this.workletNode = null;
            
            // Send 1.5 seconds of silence (16000 Hz * 1.5s * 2 bytes/sample = 48000 bytes)
            // This ensures Sarvam's VAD (silence_duration_ms=1000) detects the end of speech.
            // Split into 4KB chunks to avoid exceeding the 32KB max frame size on the backend.
            try {
                const silenceChunkSize = 4096;
                const totalSilenceBytes = 48000;
                for (let i = 0; i < totalSilenceBytes; i += silenceChunkSize) {
                    const bytesToSend = Math.min(silenceChunkSize, totalSilenceBytes - i);
                    const silence = new ArrayBuffer(bytesToSend);
                    this.realtimeClient.sendAudio(silence);
                }
            } catch (e) {
                console.error("Failed to send silence frames", e);
            }
        }
        
        if (this.sourceNode) {
            this.sourceNode.disconnect();
            this.sourceNode = null;
        }
        
        if (this.audioContext) {
            this.audioContext.close();
            this.audioContext = null;
        }
        
        if (this.mediaStream) {
            this.mediaStream.getTracks().forEach(track => track.stop());
            this.mediaStream = null;
        }
    }
}
