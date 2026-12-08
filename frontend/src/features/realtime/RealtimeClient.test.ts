import { afterEach, describe, expect, it, vi } from 'vitest';
import { RealtimeClient, voiceWebSocketUrl } from './RealtimeClient';

class TestSocket {
    static current: TestSocket;
    binaryType = '';
    onclose?: () => void;

    close() {}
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

    it('uses the page origin and upgrades HTTPS to WSS', () => {
        expect(voiceWebSocketUrl({ protocol: 'https:', host: 'prototype.test:8443' }))
            .toBe('wss://prototype.test:8443/ws/voice');
        expect(voiceWebSocketUrl({ protocol: 'http:', host: '127.0.0.1:8080' }))
            .toBe('ws://127.0.0.1:8080/ws/voice');
    });

    it('ignores old socket callbacks and reports terminal closure once', () => {
        vi.stubGlobal('WebSocket', TestSocket);
        const client = new RealtimeClient();
        const disconnected = vi.fn();
        client.onDisconnected = disconnected;
        client.connect('ws://127.0.0.1/ws/voice');
        const retired = TestSocket.current;
        client.connect('ws://127.0.0.1/ws/voice');
        retired.onclose?.();
        expect(disconnected).not.toHaveBeenCalled();
        TestSocket.current.emit({ event: 'close_session' });
        TestSocket.current.onclose?.();
        expect(disconnected).toHaveBeenCalledTimes(1);
    });

});
