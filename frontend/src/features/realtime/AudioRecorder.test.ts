import { afterEach, expect, it, vi } from "vitest";
import { AudioRecorder } from "./AudioRecorder";
import { RealtimeClient } from "./RealtimeClient";

afterEach(() => vi.unstubAllGlobals());

it("releases a microphone granted after a terminal disconnect", async () => {
    let grant!: (stream: MediaStream) => void;
    const microphone = new Promise<MediaStream>(resolve => { grant = resolve; });
    const stopTrack = vi.fn();
    vi.stubGlobal("navigator", { mediaDevices: { getUserMedia: () => microphone } });
    const recorder = new AudioRecorder(new RealtimeClient());
    const starting = recorder.startRecording();
    recorder.stopRecording(false);
    grant({ getTracks: () => [{ stop: stopTrack }] } as unknown as MediaStream);
    await starting;
    expect(stopTrack).toHaveBeenCalledOnce();
    expect(recorder.getStream()).toBeNull();
});
