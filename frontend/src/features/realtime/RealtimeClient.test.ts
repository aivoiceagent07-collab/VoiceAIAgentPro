import { afterEach, describe, expect, it, vi } from 'vitest';
import { RealtimeClient } from './RealtimeClient';

class TestSocket {
    static current: TestSocket;
    binaryType = '';
    onmessage?: (event: { data: string }) => void;

    constructor() {
        TestSocket.current = this;
    }

    emit(event: object) {
        this.onmessage?.({ data: JSON.stringify(event) });
    }
}

describe('RealtimeClient error events', () => {
    afterEach(() => vi.unstubAllGlobals());

    it('passes the server message and supports recovering from an LLM failure', () => {
        vi.stubGlobal('WebSocket', TestSocket);
        const client = new RealtimeClient();
        const error = vi.fn();
        client.onError = error;
        client.connect('ws://127.0.0.1/ws/voice');

        TestSocket.current.emit({
            event: 'error',
            code: 'llm_failed',
            message: 'OpenRouter rate limit reached. Try again later.',
            category: 'rate_limit',
            recoverable: true
        });
        expect(error).toHaveBeenCalledWith('llm_failed', 'OpenRouter rate limit reached. Try again later.', true);
    });

    it('keeps existing error events compatible and terminal by default', () => {
        vi.stubGlobal('WebSocket', TestSocket);
        const client = new RealtimeClient();
        const error = vi.fn();
        client.onError = error;
        client.connect('ws://127.0.0.1/ws/voice');

        TestSocket.current.emit({ event: 'error', code: 'tts_failed', message: 'TTS failed.' });
        expect(error).toHaveBeenCalledWith('tts_failed', 'TTS failed.', false);
    });
});
