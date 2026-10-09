import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest';
import { AudioPlayer } from './AudioPlayer';

(global as unknown as { window: typeof global }).window = global;

describe('AudioPlayer', () => {
    let player: AudioPlayer;
    let mockContext: Record<string, unknown>;
    let mockBuffer: { duration: number, getChannelData: () => Float32Array };
    let mockSource: { buffer: null, connect: () => void, start: () => void, stop: () => void, disconnect: () => void };

    beforeEach(() => {
        mockBuffer = {
            duration: 1.0,
            getChannelData: vi.fn().mockReturnValue(new Float32Array(100))
        };

        mockSource = {
            buffer: null,
            connect: vi.fn(),
            start: vi.fn(),
            stop: vi.fn(),
            disconnect: vi.fn()
        };

        mockContext = {
            currentTime: 0,
            createBuffer: vi.fn().mockReturnValue(mockBuffer),
            createBufferSource: vi.fn().mockReturnValue(mockSource),
            decodeAudioData: vi.fn(),
            destination: {},
            close: vi.fn()
        };

        (window as unknown as { AudioContext: unknown }).AudioContext = class {
            constructor() {
                return mockContext;
            }
        };
        
        player = new AudioPlayer();
    });

    afterEach(() => {
        vi.clearAllMocks();
    });

    it('should initialize AudioContext on playChunk', async () => {
        const buffer = new ArrayBuffer(2);
        await player.playChunk(buffer);
        expect(mockContext.createBuffer).toHaveBeenCalled();
    });

    it('should correctly convert PCM16 to Float32 without hiss', async () => {
        // Create a buffer with known Int16 values
        const int16Array = new Int16Array([
            0,          // 0.0
            32767,      // 1.0
            -32768,     // -1.0
            16383       // ~0.5
        ]);
        
        await player.playChunk(int16Array.buffer);

        // Verify createBuffer was called
        expect(mockContext.createBuffer).toHaveBeenCalledWith(1, 4, 16000);

        // Verify the Float32Array conversion
        const channelData = mockBuffer.getChannelData();
        
        // 0 -> 0
        expect(channelData[0]).toBeCloseTo(0, 4);
        // 32767 -> 32767 / 32767 = 1.0
        expect(channelData[1]).toBeCloseTo(1.0, 4);
        // -32768 -> -32768 / 32768 = -1.0
        expect(channelData[2]).toBeCloseTo(-1.0, 4);
        // 16383 -> 16383 / 32767 = 0.5
        expect(channelData[3]).toBeCloseTo(0.5, 4);

        // Verify source node was connected and started
        expect(mockSource.connect).toHaveBeenCalledWith(mockContext.destination);
        expect(mockSource.start).toHaveBeenCalled();
    });
});
