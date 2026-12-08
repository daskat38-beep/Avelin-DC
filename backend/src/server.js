import 'dotenv/config';
import express from 'express';
import cors from 'cors';
import helmet from 'helmet';
import rateLimit from 'express-rate-limit';
import crypto from 'node:crypto';

const app = express();
const PORT = Number(process.env.PORT || 8080);
const PROXY_AUTH_TOKEN = process.env.PROXY_AUTH_TOKEN || '';

app.use(helmet());
app.use(cors({ origin: process.env.ALLOWED_ORIGINS || '*' }));
app.use(express.json({ limit: '15mb' }));

const limiter = rateLimit({
  windowMs: 60 * 1000,
  max: 45,
  standardHeaders: true,
  legacyHeaders: false,
  message: { error: { message: 'Rate limit exceeded. Please retry shortly.' } }
});
app.use('/v1/', limiter);

// Timing-safe Bearer token verification
function requireAuth(req, res, next) {
  if (!PROXY_AUTH_TOKEN) {
    return res.status(500).json({ error: { message: 'Server PROXY_AUTH_TOKEN is not configured.' } });
  }
  const authHeader = req.headers.authorization || '';
  const token = authHeader.startsWith('Bearer ') ? authHeader.slice(7).trim() : '';
  if (!token) {
    return res.status(401).json({ error: { message: 'Missing Bearer authentication token.' } });
  }
  const expectedBuf = Buffer.from(PROXY_AUTH_TOKEN);
  const actualBuf = Buffer.from(token);
  if (expectedBuf.length !== actualBuf.length || !crypto.timingSafeEqual(expectedBuf, actualBuf)) {
    return res.status(403).json({ error: { message: 'Invalid proxy authentication token.' } });
  }
  return next();
}

app.get('/health', (_req, res) => {
  res.json({
    status: 'ok',
    providers: {
      anthropic: Boolean(process.env.ANTHROPIC_API_KEY),
      openai: Boolean(process.env.OPENAI_API_KEY),
      openrouter: Boolean(process.env.OPENROUTER_API_KEY),
      gemini: Boolean(process.env.GEMINI_API_KEY)
    }
  });
});

app.post('/v1/chat/stream', requireAuth, async (req, res) => {
  const { model = 'proxy-auto', messages, temperature = 0.25 } = req.body || {};

  if (!Array.isArray(messages) || messages.length === 0) {
    return res.status(400).json({ error: { message: 'Request body must include non-empty messages array.' } });
  }

  res.setHeader('Content-Type', 'text/event-stream; charset=utf-8');
  res.setHeader('Cache-Control', 'no-cache, no-transform');
  res.setHeader('Connection', 'keep-alive');

  const controller = new AbortController();
  req.on('close', () => controller.abort());

  try {
    const target = resolveRoute(model);
    if (!target) {
      res.write(`data: ${JSON.stringify({ error: { message: 'No upstream provider key configured on proxy server.' } })}\n\n`);
      res.write('data: [DONE]\n\n');
      return res.end();
    }

    if (target.provider === 'anthropic') {
      await streamAnthropic(target.modelId, messages, temperature, controller.signal, res);
    } else if (target.provider === 'openai' || target.provider === 'openrouter') {
      await streamOpenAiCompatible(target, messages, temperature, controller.signal, res);
    } else if (target.provider === 'gemini') {
      await streamGemini(target.modelId, messages, temperature, controller.signal, res);
    }
    res.write('data: [DONE]\n\n');
    return res.end();
  } catch (err) {
    if (err.name !== 'AbortError') {
      res.write(`data: ${JSON.stringify({ error: { message: err.message || 'Upstream error' } })}\n\n`);
    }
    return res.end();
  }
});

function resolveRoute(requestedModel) {
  if (requestedModel.startsWith('anthropic/') && process.env.ANTHROPIC_API_KEY) {
    return { provider: 'anthropic', modelId: requestedModel.replace('anthropic/', ''), apiKey: process.env.ANTHROPIC_API_KEY };
  }
  if (requestedModel.startsWith('openai/') && process.env.OPENAI_API_KEY) {
    return { provider: 'openai', url: 'https://api.openai.com/v1/chat/completions', modelId: requestedModel.replace('openai/', ''), apiKey: process.env.OPENAI_API_KEY };
  }
  if (requestedModel.startsWith('gemini/') && process.env.GEMINI_API_KEY) {
    return { provider: 'gemini', modelId: requestedModel.replace('gemini/', ''), apiKey: process.env.GEMINI_API_KEY };
  }
  if (process.env.ANTHROPIC_API_KEY) {
    return { provider: 'anthropic', modelId: 'claude-sonnet-4-20250514', apiKey: process.env.ANTHROPIC_API_KEY };
  }
  if (process.env.OPENAI_API_KEY) {
    return { provider: 'openai', url: 'https://api.openai.com/v1/chat/completions', modelId: 'gpt-4.1', apiKey: process.env.OPENAI_API_KEY };
  }
  if (process.env.OPENROUTER_API_KEY) {
    return { provider: 'openrouter', url: 'https://openrouter.ai/api/v1/chat/completions', modelId: 'anthropic/claude-sonnet-4', apiKey: process.env.OPENROUTER_API_KEY };
  }
  if (process.env.GEMINI_API_KEY) {
    return { provider: 'gemini', modelId: 'gemini-2.5-flash', apiKey: process.env.GEMINI_API_KEY };
  }
  return null;
}

async function streamOpenAiCompatible(target, messages, temperature, signal, res) {
  const upstream = await fetch(target.url, {
    method: 'POST',
    signal,
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${target.apiKey}`
    },
    body: JSON.stringify({ model: target.modelId, messages, temperature, stream: true })
  });
  if (!upstream.ok) {
    throw new Error(`Upstream HTTP ${upstream.status}`);
  }
  const reader = upstream.body.getReader();
  const decoder = new TextDecoder();
  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    res.write(decoder.decode(value, { stream: true }));
  }
}

async function streamAnthropic(modelId, messages, temperature, signal, res) {
  const systemMsg = messages.find((m) => m.role === 'system')?.content || '';
  const chatMessages = messages.filter((m) => m.role !== 'system');
  const upstream = await fetch('https://api.anthropic.com/v1/messages', {
    method: 'POST',
    signal,
    headers: {
      'Content-Type': 'application/json',
      'x-api-key': process.env.ANTHROPIC_API_KEY,
      'anthropic-version': '2023-06-01'
    },
    body: JSON.stringify({
      model: modelId,
      max_tokens: 8192,
      temperature,
      system: typeof systemMsg === 'string' ? systemMsg : '',
      messages: chatMessages,
      stream: true
    })
  });
  if (!upstream.ok) {
    throw new Error(`Anthropic HTTP ${upstream.status}`);
  }
  const reader = upstream.body.getReader();
  const decoder = new TextDecoder();
  let buffer = '';
  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    buffer += decoder.decode(value, { stream: true });
    const lines = buffer.split('\n');
    buffer = lines.pop() || '';
    for (const line of lines) {
      if (!line.startsWith('data:')) continue;
      const raw = line.slice(5).trim();
      if (!raw || raw === '[DONE]') continue;
      try {
        const evt = JSON.parse(raw);
        if (evt.type === 'content_block_delta' && evt.delta?.text) {
          res.write(`data: ${JSON.stringify({ choices: [{ delta: { content: evt.delta.text } }] })}\n\n`);
        }
      } catch {
        // ignore partial chunk
      }
    }
  }
}

async function streamGemini(modelId, messages, temperature, signal, res) {
  const systemText = messages.find((m) => m.role === 'system')?.content || '';
  const contents = messages
    .filter((m) => m.role !== 'system')
    .map((m) => ({
      role: m.role === 'assistant' ? 'model' : 'user',
      parts: [{ text: typeof m.content === 'string' ? m.content : JSON.stringify(m.content) }]
    }));

  const url = `https://generativelanguage.googleapis.com/v1beta/models/${modelId}:streamGenerateContent?alt=sse`;
  const upstream = await fetch(url, {
    method: 'POST',
    signal,
    headers: {
      'Content-Type': 'application/json',
      'x-goog-api-key': process.env.GEMINI_API_KEY
    },
    body: JSON.stringify({
      systemInstruction: systemText ? { parts: [{ text: systemText }] } : undefined,
      contents,
      generationConfig: { temperature }
    })
  });
  if (!upstream.ok) {
    throw new Error(`Gemini HTTP ${upstream.status}`);
  }
  const reader = upstream.body.getReader();
  const decoder = new TextDecoder();
  let buffer = '';
  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    buffer += decoder.decode(value, { stream: true });
    const lines = buffer.split('\n');
    buffer = lines.pop() || '';
    for (const line of lines) {
      if (!line.startsWith('data:')) continue;
      const raw = line.slice(5).trim();
      if (!raw) continue;
      try {
        const parsed = JSON.parse(raw);
        const text = parsed?.candidates?.[0]?.content?.parts?.[0]?.text;
        if (text) {
          res.write(`data: ${JSON.stringify({ choices: [{ delta: { content: text } }] })}\n\n`);
        }
      } catch {
        // ignore partial chunk
      }
    }
  }
}

app.listen(PORT, () => {
  console.log(`Codex AI Backend Proxy listening on port ${PORT}`);
});
