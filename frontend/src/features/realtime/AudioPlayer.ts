export type PlaybackPurpose = "NORMAL" | "CLOSING";

interface TrackedSource {
    node: AudioBufferSourceNode;
    purpose: PlaybackPurpose;
    generation: number;
}

export class AudioPlayer {
    private audioContext: AudioContext | null = null;
    private nextPlayTime: number = 0;
    
    private sourceNodes: TrackedSource[] = [];
    
    private currentPurpose: PlaybackPurpose = "NORMAL";
    private currentGeneration: number = 0;

    public isPlaying(): boolean {
        return this.sourceNodes.length > 0;
    }

    public setPlaybackContext(purpose: PlaybackPurpose, generation: number): void {
        console.log(`[AUDIO_TRACE] setPlaybackContext purpose=${purpose} generation=${generation} timestamp=${performance.now()}`);
        this.currentPurpose = purpose;
        this.currentGeneration = generation;
    }

    public markCurrentPlaybackAsClosing(generation: number): void {
        console.log(`[AUDIO_TRACE] markCurrentPlaybackAsClosing generation=${generation} timestamp=${performance.now()} currentNodes=${this.sourceNodes.length}`);
        this.currentPurpose = "CLOSING";
        this.currentGeneration = generation;
        this.sourceNodes.forEach(tracked => {
            console.log(`[AUDIO_TRACE] Updating tracked node purpose=${tracked.purpose}->CLOSING gen=${tracked.generation}->${generation}`);
            tracked.purpose = "CLOSING";
            tracked.generation = generation;
        });
    }

    public init(): void {
        if (!this.audioContext) {
            // eslint-disable-next-line @typescript-eslint/no-explicit-any
            const AudioContextClass = window.AudioContext || (window as any).webkitAudioContext;
            this.audioContext = new AudioContextClass({
                sampleRate: 16000
            });
            this.nextPlayTime = this.audioContext.currentTime;
        }
    }

    public async playChunk(audioData: ArrayBuffer): Promise<void> {
        if (!this.audioContext) {
            this.init();
        }
        this.playPcm16(audioData);
    }

    public onPlaybackStateChange?: (isPlaying: boolean, purpose?: PlaybackPurpose, generation?: number) => void;

    private scheduleBuffer(audioBuffer: AudioBuffer): void {
        const source = this.audioContext!.createBufferSource();
        source.buffer = audioBuffer;
        source.connect(this.audioContext!.destination);

        if (this.nextPlayTime < this.audioContext!.currentTime) {
            this.nextPlayTime = this.audioContext!.currentTime;
        }

        console.log(`[AUDIO_TRACE] scheduleBuffer timestamp=${performance.now()} currentPurpose=${this.currentPurpose} currentGeneration=${this.currentGeneration} queueSize=${this.sourceNodes.length}`);
        source.start(this.nextPlayTime);
        
        const tracked: TrackedSource = {
            node: source,
            purpose: this.currentPurpose,
            generation: this.currentGeneration
        };
        this.sourceNodes.push(tracked);
        
        if (this.sourceNodes.length === 1 && this.onPlaybackStateChange) {
            this.onPlaybackStateChange(true, tracked.purpose, tracked.generation);
        }

        // cleanup node when done
        source.onended = () => {
            console.log(`[AUDIO_TRACE] SOURCE_ONENDED currentTime=${this.audioContext!.currentTime} nextPlayTime=${this.nextPlayTime} remainingNodes=${this.sourceNodes.length - 1} timestamp=${performance.now()}`);
            const index = this.sourceNodes.indexOf(tracked);
            if (index > -1) {
                this.sourceNodes.splice(index, 1);
            }
            if (this.sourceNodes.length === 0) {
                console.log(`[AUDIO_TRACE] PLAYBACK_COMPLETE purpose=${tracked.purpose} generation=${tracked.generation} timestamp=${performance.now()}`);
                if (this.onPlaybackStateChange) {
                    this.onPlaybackStateChange(false, tracked.purpose, tracked.generation);
                }
            }
        };

        this.nextPlayTime += audioBuffer.duration;
    }

    public playPcm16(pcmData: ArrayBuffer): void {
        console.log(`[AUDIO_TRACE] playPcm16 timestamp=${performance.now()} bytes=${pcmData.byteLength} currentPurpose=${this.currentPurpose} currentGeneration=${this.currentGeneration}`);
        if (!this.audioContext) {
            this.init();
        }

        const dataView = new DataView(pcmData);
        const length = pcmData.byteLength / 2;
        const float32 = new Float32Array(length);
        
        for (let i = 0; i < length; i++) {
            // Sarvam (and standard linear16) uses little-endian byte order.
            const int16 = dataView.getInt16(i * 2, true);
            float32[i] = int16 < 0 ? int16 / 0x8000 : int16 / 0x7FFF;
        }

        const audioBuffer = this.audioContext!.createBuffer(1, float32.length, 16000);
        audioBuffer.getChannelData(0).set(float32);
        
        this.scheduleBuffer(audioBuffer);
    }

    public clear(): void {
        this.sourceNodes.forEach(tracked => {
            try {
                tracked.node.stop();
                tracked.node.disconnect();
            } catch (e) {
                // ignore
            }
        });
        const wasPlaying = this.sourceNodes.length > 0;
        // If it was playing, we might want to capture its context for the event
        let lastPurpose: PlaybackPurpose = "NORMAL";
        let lastGen: number = 0;
        if (wasPlaying) {
            const lastTracked = this.sourceNodes[this.sourceNodes.length - 1];
            lastPurpose = lastTracked.purpose;
            lastGen = lastTracked.generation;
        }
        
        this.sourceNodes = [];
        if (this.audioContext) {
            this.nextPlayTime = this.audioContext.currentTime;
        }
        if (wasPlaying && this.onPlaybackStateChange) {
            this.onPlaybackStateChange(false, lastPurpose, lastGen);
        }
    }

    public cleanup(): void {
        this.clear();
        if (this.audioContext) {
            this.audioContext.close();
            this.audioContext = null;
        }
        this.nextPlayTime = 0;
    }
}
