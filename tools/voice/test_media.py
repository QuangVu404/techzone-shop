"""Decoder regression tests; these validate real PyAV handling without loading ASR weights."""
import io
import unittest
import wave
import numpy as np
from asr_server import decode, signature, MediaError


def wav(seconds=1,silent=False):
    data=io.BytesIO()
    with wave.open(data,"wb") as output:
        output.setnchannels(1);output.setsampwidth(2);output.setframerate(16000)
        signal=np.zeros(int(seconds*16000)) if silent else np.sin(np.arange(int(seconds*16000))*2*np.pi*440/16000)*2000
        output.writeframes(signal.astype("<i2").tobytes())
    return data.getvalue()


class MediaTest(unittest.TestCase):
    def failure(self,data,code):
        with self.assertRaises(MediaError) as failure:decode(data,30)
        self.assertEqual(failure.exception.code,code)

    def test_empty(self):self.failure(b"","EMPTY_AUDIO")
    def test_disguised(self):self.failure(b"<html>fake wav</html>","UNSUPPORTED_MEDIA")
    def test_corrupt_known_header(self):self.failure(b"RIFF0000WAVEbroken","INVALID_AUDIO")
    def test_silence(self):self.failure(wav(silent=True),"NO_SPEECH")
    def test_duration_ignores_claimed_container_metadata(self):self.failure(wav(30.1),"AUDIO_TOO_LONG")
    def test_actual_pcm_duration_and_samples(self):
        audio,duration=decode(wav(1.25),30)
        self.assertEqual(len(audio),20000);self.assertEqual(duration,1.25)
    def test_stereo_resampling(self):
        data=io.BytesIO()
        with wave.open(data,"wb") as output:
            output.setnchannels(2);output.setsampwidth(2);output.setframerate(48000)
            output.writeframes(np.tile(np.array([1000,-500],dtype="<i2"),(48000,1)).tobytes())
        audio,duration=decode(data.getvalue(),30)
        self.assertEqual(len(audio),16000);self.assertEqual(duration,1)
    def test_supported_magic(self):
        for data in [b"fLaC123",b"OggS123",b"\x1aE\xdf\xa3",b"ID3audio",b"\xff\xfb123"]:self.assertIsNotNone(signature(data))


if __name__=="__main__":unittest.main()
