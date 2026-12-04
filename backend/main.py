import io
import os
import wave
from typing import Optional

import httpx
from fastapi import FastAPI, File, Form, Header, HTTPException, UploadFile
from fastapi.responses import JSONResponse

app = FastAPI(title="LiveCaption AI Backend", version="1.0.0")
ALLOWED_TARGETS = {"ar", "en", "de", "ru", "es"}
LANGUAGE_NAMES = {"ar": "Arabic", "en": "English", "de": "German", "ru": "Russian", "es": "Spanish"}
WHISPER_LANGUAGE_CODES = {"arabic": "ar", "english": "en", "german": "de", "russian": "ru", "spanish": "es"}
GROQ_BASE = "https://api.groq.com/openai/v1"
OPENAI_BASE = "https://api.openai.com/v1"


def check_token(token: Optional[str]):
    expected = os.getenv("APP_ACCESS_TOKEN", "").strip()
    if expected and token != expected:
        raise HTTPException(status_code=401, detail="Invalid app access token")


def wav_bytes_valid(data: bytes) -> bytes:
    if len(data) < 44 or len(data) > 2_000_000:
        raise HTTPException(status_code=400, detail="Audio chunk size is invalid")
    try:
        with wave.open(io.BytesIO(data), "rb") as wav:
            if wav.getnchannels() != 1 or wav.getsampwidth() != 2 or wav.getframerate() != 16000:
                raise HTTPException(status_code=400, detail="Expected mono PCM16 audio at 16 kHz")
    except wave.Error:
        raise HTTPException(status_code=400, detail="Invalid WAV audio")
    return data


async def groq_transcribe(audio: bytes):
    key = os.getenv("GROQ_API_KEY", "")
    if not key:
        raise RuntimeError("GROQ_API_KEY is not configured")
    async with httpx.AsyncClient(timeout=35) as client:
        response = await client.post(
            f"{GROQ_BASE}/audio/transcriptions",
            headers={"Authorization": f"Bearer {key}"},
            files={"file": ("chunk.wav", audio, "audio/wav")},
            data={"model": os.getenv("GROQ_STT_MODEL", "whisper-large-v3-turbo"), "response_format": "verbose_json"},
        )
        response.raise_for_status()
        return response.json()


async def groq_translate(text: str, target: str) -> str:
    key = os.getenv("GROQ_API_KEY", "")
    async with httpx.AsyncClient(timeout=25) as client:
        response = await client.post(
            f"{GROQ_BASE}/chat/completions",
            headers={"Authorization": f"Bearer {key}"},
            json={
                "model": os.getenv("GROQ_TRANSLATION_MODEL", "llama-3.3-70b-versatile"),
                "temperature": 0.1,
                "max_tokens": 220,
                "messages": [
                    {"role": "system", "content": f"Translate the input naturally into {LANGUAGE_NAMES[target]}. Preserve meaning and tone. Return only the translation, with no explanation or quotation marks."},
                    {"role": "user", "content": text},
                ],
            },
        )
        response.raise_for_status()
        return response.json()["choices"][0]["message"]["content"].strip()


async def openai_transcribe(audio: bytes):
    key = os.getenv("OPENAI_API_KEY", "")
    if not key:
        raise RuntimeError("OPENAI_API_KEY is not configured")
    async with httpx.AsyncClient(timeout=35) as client:
        response = await client.post(
            f"{OPENAI_BASE}/audio/transcriptions",
            headers={"Authorization": f"Bearer {key}"},
            files={"file": ("chunk.wav", audio, "audio/wav")},
            data={"model": os.getenv("OPENAI_STT_MODEL", "whisper-1"), "response_format": "verbose_json"},
        )
        response.raise_for_status()
        return response.json()


async def openai_translate(text: str, target: str) -> str:
    key = os.getenv("OPENAI_API_KEY", "")
    async with httpx.AsyncClient(timeout=25) as client:
        response = await client.post(
            f"{OPENAI_BASE}/chat/completions",
            headers={"Authorization": f"Bearer {key}"},
            json={
                "model": os.getenv("OPENAI_TRANSLATION_MODEL", "gpt-4o-mini"),
                "temperature": 0.1,
                "max_tokens": 220,
                "messages": [
                    {"role": "system", "content": f"Translate naturally into {LANGUAGE_NAMES[target]}. Return only the translation."},
                    {"role": "user", "content": text},
                ],
            },
        )
        response.raise_for_status()
        return response.json()["choices"][0]["message"]["content"].strip()


async def run_provider(audio: bytes, target: str):
    provider = os.getenv("AI_PROVIDER", "groq").lower()
    providers = [provider]
    if provider == "groq" and os.getenv("OPENAI_API_KEY"):
        providers.append("openai")
    last_error = None
    for name in providers:
        try:
            if name == "openai":
                transcription = await openai_transcribe(audio)
                translate = openai_translate
            else:
                transcription = await groq_transcribe(audio)
                translate = groq_translate
            text = (transcription.get("text") or "").strip()
            source_raw = (transcription.get("language") or "").lower()
            source = WHISPER_LANGUAGE_CODES.get(source_raw, source_raw)
            if not text:
                return {"text": "", "source": source, "target": target}
            if source and source not in ALLOWED_TARGETS:
                return {"text": "", "source": source, "target": target, "notice": "Unsupported source language"}
            if source == target:
                translated = text
            else:
                translated = await translate(text, target)
            return {"text": translated, "source": source, "target": target}
        except Exception as exc:
            last_error = exc
            print("PROVIDER ERROR:", repr(exc), flush=True)
    raise HTTPException(status_code=502, detail=f"AI provider failed: {str(last_error)[:300]}")


@app.get("/health")
async def health():
    return {"status": "ok", "service": "LiveCaption AI", "provider": os.getenv("AI_PROVIDER", "groq")}


@app.post("/translate")
async def translate_audio(
    audio: UploadFile = File(...),
    target_language: str = Form("ar"),
    x_app_token: Optional[str] = Header(default=None),
):
    check_token(x_app_token)
    target = target_language.lower().strip()
    if target not in ALLOWED_TARGETS:
        raise HTTPException(status_code=400, detail="Unsupported target language")
    data = wav_bytes_valid(await audio.read())
    result = await run_provider(data, target)
    return JSONResponse(result)
