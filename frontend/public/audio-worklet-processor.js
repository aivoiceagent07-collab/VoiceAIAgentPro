class AudioCaptureProcessor extends AudioWorkletProcessor {
    constructor() {
        super();
        this.targetSampleRate = 16000;
        this.buffer = [];
        
        // This is updated when the processor is initialized from the main thread
        this.inputSampleRate = sampleRate; 
    }

    process(inputs, outputs, parameters) {
        const input = inputs[0];
        if (input.length > 0) {
            const channelData = input[0]; // Mono
            
            // Resample if necessary
            let resampledData = channelData;
            if (this.inputSampleRate !== this.targetSampleRate) {
                resampledData = this.resample(channelData, this.inputSampleRate, this.targetSampleRate);
            }

            // Convert Float32 to Int16 PCM
            const pcm16 = new Int16Array(resampledData.length);
            for (let i = 0; i < resampledData.length; i++) {
                let s = Math.max(-1, Math.min(1, resampledData[i]));
                pcm16[i] = s < 0 ? s * 0x8000 : s * 0x7FFF;
            }

            // Send to main thread
            this.port.postMessage(pcm16.buffer, [pcm16.buffer]);
        }
        return true;
    }

    // Basic linear interpolation resampler
    resample(inputBuffer, inRate, outRate) {
        const ratio = inRate / outRate;
        const newLength = Math.round(inputBuffer.length / ratio);
        const result = new Float32Array(newLength);
        
        for (let i = 0; i < newLength; i++) {
            const pos = i * ratio;
            const idx = Math.floor(pos);
            const frac = pos - idx;
            
            const p0 = inputBuffer[idx] || 0;
            const p1 = inputBuffer[idx + 1] || p0;
            
            result[i] = p0 + (p1 - p0) * frac;
        }
        
        return result;
    }
}

registerProcessor('audio-capture-processor', AudioCaptureProcessor);
