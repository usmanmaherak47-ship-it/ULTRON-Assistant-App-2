import type { AppConfig } from './config.ts';
import { redactSecrets } from './security.ts';

export interface AiGenerateRequest {
  prompt: string;
  systemInstruction?: string;
  useGoogleSearchGrounding?: boolean;
  maxOutputTokens?: number;
}

export interface AiGenerateResponse {
  ok: boolean;
  provider: string;
  model: string;
  text: string;
  sources: Array<{ title: string; url: string }>;
  error?: string;
}

export interface AiProvider {
  readonly id: string;
  isConfigured(): boolean;
  generate(req: AiGenerateRequest): Promise<AiGenerateResponse>;
}

/** Gemini REST + optional Google Search Grounding (reads key ONLY from Secret Manager env). */
export class GeminiProvider implements AiProvider {
  readonly id = 'gemini';
  private apiKey: string;
  private model: string;

  constructor(apiKey: string, model = 'gemini-flash-latest') {
    this.apiKey = apiKey;
    this.model = model;
  }

  isConfigured(): boolean {
    return Boolean(this.apiKey);
  }

  async generate(req: AiGenerateRequest): Promise<AiGenerateResponse> {
    if (!this.apiKey) {
      return { ok: false, provider: this.id, model: this.model, text: '', sources: [], error: 'GEMINI_API_KEY NOT_CONFIGURED on server.' };
    }
    const payload: Record<string, unknown> = {
      contents: [{ parts: [{ text: req.prompt }] }],
      generationConfig: { maxOutputTokens: Math.min(req.maxOutputTokens || 1024, 4096) },
    };
    if (req.systemInstruction) {
      payload.system_instruction = { parts: [{ text: req.systemInstruction }] };
    }
    if (req.useGoogleSearchGrounding) {
      payload.tools = [{ google_search: {} }];
    }
    const res = await fetch(
      `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(this.model)}:generateContent`,
      {
        method: 'POST',
        headers: { 'x-goog-api-key': this.apiKey, 'Content-Type': 'application/json' },
        body: JSON.stringify(payload),
      },
    );
    const raw = await res.text();
    if (!res.ok) {
      return { ok: false, provider: this.id, model: this.model, text: '', sources: [], error: `HTTP ${res.status}: ${redactSecrets(raw).slice(0, 180)}` };
    }
    const data = JSON.parse(raw) as {
      candidates?: Array<{
        content?: { parts?: Array<{ text?: string }> };
        groundingMetadata?: { groundingChunks?: Array<{ web?: { title?: string; uri?: string } }> };
      }>;
    };
    const cand = data.candidates?.[0];
    const text = (cand?.content?.parts || []).map((p) => p.text || '').join('').trim();
    const sources = (cand?.groundingMetadata?.groundingChunks || [])
      .map((c) => c.web)
      .filter((w): w is { title?: string; uri: string } => Boolean(w?.uri))
      .map((w) => ({ title: w.title || w.uri, url: w.uri }));
    return { ok: true, provider: this.id, model: this.model, text, sources };
  }
}

/** OpenRouter fallback provider (reads key ONLY from Secret Manager env). */
export class OpenRouterProvider implements AiProvider {
  readonly id = 'openrouter';
  private apiKey: string;
  private model: string;

  constructor(apiKey: string, model = 'openai/gpt-4o-mini') {
    this.apiKey = apiKey;
    this.model = model;
  }

  isConfigured(): boolean {
    return Boolean(this.apiKey);
  }

  async generate(req: AiGenerateRequest): Promise<AiGenerateResponse> {
    if (!this.apiKey) {
      return { ok: false, provider: this.id, model: this.model, text: '', sources: [], error: 'OPENROUTER_API_KEY NOT_CONFIGURED on server.' };
    }
    const messages: Array<{ role: string; content: string }> = [];
    if (req.systemInstruction) messages.push({ role: 'system', content: req.systemInstruction });
    messages.push({ role: 'user', content: req.prompt });
    const res = await fetch('https://openrouter.ai/api/v1/chat/completions', {
      method: 'POST',
      headers: { Authorization: `Bearer ${this.apiKey}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({ model: this.model, messages, max_tokens: Math.min(req.maxOutputTokens || 1024, 4096) }),
    });
    const raw = await res.text();
    if (!res.ok) {
      return { ok: false, provider: this.id, model: this.model, text: '', sources: [], error: `HTTP ${res.status}: ${redactSecrets(raw).slice(0, 180)}` };
    }
    const data = JSON.parse(raw) as { choices?: Array<{ message?: { content?: string } }> };
    return { ok: true, provider: this.id, model: this.model, text: data.choices?.[0]?.message?.content?.trim() || '', sources: [] };
  }
}

export class AiModelGateway {
  private providers: AiProvider[];

  constructor(cfg: AppConfig) {
    this.providers = [new GeminiProvider(cfg.geminiApiKey), new OpenRouterProvider(cfg.openRouterApiKey)];
  }

  statusSummary(): Array<{ id: string; configured: boolean }> {
    return this.providers.map((p) => ({ id: p.id, configured: p.isConfigured() }));
  }

  async generate(req: AiGenerateRequest): Promise<AiGenerateResponse> {
    for (const p of this.providers) {
      if (!p.isConfigured()) continue;
      if (req.useGoogleSearchGrounding && p.id !== 'gemini') continue;
      const out = await p.generate(req);
      if (out.ok) return out;
    }
    return {
      ok: false,
      provider: 'gateway',
      model: 'none',
      text: '',
      sources: [],
      error: 'No server-side AI provider key is configured in Secret Manager yet.',
    };
  }
}
