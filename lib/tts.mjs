import { AppError } from './model.mjs';

export const TTS_PROVIDER_PRESETS = {
  siliconflow: {
    id: 'siliconflow',
    label: '硅基流动 SiliconFlow (CosyVoice2)',
    baseUrl: 'https://api.siliconflow.cn/v1/audio/speech',
    model: 'FunAudioLLM/CosyVoice2-0.5B',
    defaultVoice: 'FunAudioLLM/CosyVoice2-0.5B:bella',
  },
  minimax: {
    id: 'minimax',
    label: 'MiniMax 海螺语音 (t2a_v2)',
    baseUrl: 'https://api.minimaxi.com/v1/t2a_v2',
    model: 'speech-02-hd',
    defaultVoice: '',
  },
  fish: {
    id: 'fish',
    label: 'Fish Audio (v1/tts)',
    baseUrl: 'https://api.fish.audio/v1/tts',
    model: 's3-pro',
    defaultVoice: '',
  },
  openai: {
    id: 'openai',
    label: '通用 OpenAI 兼容 (/v1/audio/speech)',
    baseUrl: 'https://api.openai.com/v1/audio/speech',
    model: 'tts-1',
    defaultVoice: 'alloy',
  },
};

const VALID_PROVIDERS = Object.keys(TTS_PROVIDER_PRESETS);
const VALID_VOICE_MODES = ['normal', 'voice_only'];

function redactTtsSecrets(raw, secretKey = '') {
  let out = String(raw || '');
  if (secretKey) out = out.split(secretKey).join('[REDACTED]');
  return out
    .replace(/Bearer\s+[A-Za-z0-9._~+/=-]{8,}/gi, 'Bearer [REDACTED]')
    .replace(/\b(?:sk|pk|rk|key|tok)-[A-Za-z0-9_-]{8,}\b/gi, '[REDACTED]')
    .replace(/((?:api[_-]?key|token|authorization)\s*[:=]\s*["']?)[^\s"',}]+/gi, '$1[REDACTED]');
}

export function validateTtsUrl(raw) {
  const clean = String(raw || '').trim();
  if (!clean) return '';
  if (clean.length > 500) throw new AppError('TTS 接口地址不能超过 500 个字符。', 400);
  let parsed;
  try {
    parsed = new URL(clean);
  } catch {
    throw new AppError('TTS 接口地址格式无效，请填写完整的 http:// 或 https:// 地址。', 400);
  }
  if (!['http:', 'https:'].includes(parsed.protocol)) {
    throw new AppError('TTS 接口地址仅支持 http:// 或 https:// 协议。', 400);
  }
  return clean;
}

export function sanitizeTextForSpeech(raw) {
  const cleaned = String(raw || '')
    .replace(/```[\s\S]*?```/g, ' ')
    .replace(/`([^`]+)`/g, '$1')
    .replace(/\[([^\]]+)\]\((https?:\/\/[^\s)]+)\)/g, '$1')
    .replace(/https?:\/\/\S+/g, ' ')
    .replace(/\[表情:[^\]\n]{1,24}\]/g, '')
    .replace(/\[\d{1,2}\]/g, '')
    .replace(/\s*\|\|\|\s*/g, '，')
    .replace(/[*#_>~]+/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
  return cleaned.slice(0, 1200);
}

export function createTtsService(store, options = {}) {
  const fetchImpl = options.fetchImpl || globalThis.fetch;
  const keyStore = options.ttsKeyStore || null;
  let memoryKey = typeof options.ttsApiKey === 'string'
    ? options.ttsApiKey.trim()
    : (keyStore?.read() ?? '');

  function readRawSettings() {
    const all = store.settings();
    const provider = VALID_PROVIDERS.includes(all.ttsProvider) ? all.ttsProvider : 'siliconflow';
    const preset = TTS_PROVIDER_PRESETS[provider];
    const baseUrl = typeof all.ttsBaseUrl === 'string' && all.ttsBaseUrl.trim()
      ? all.ttsBaseUrl.trim()
      : preset.baseUrl;
    const model = typeof all.ttsModel === 'string' && all.ttsModel.trim()
      ? all.ttsModel.trim()
      : preset.model;
    const defaultVoice = typeof all.ttsDefaultVoice === 'string' ? all.ttsDefaultVoice.trim() : '';
    const speed = Number.isFinite(Number(all.ttsSpeed))
      ? Math.min(2.0, Math.max(0.5, Number(all.ttsSpeed)))
      : 1.0;
    const voiceMode = VALID_VOICE_MODES.includes(all.ttsVoiceMode) ? all.ttsVoiceMode : 'normal';
    const autoPlay = Boolean(all.ttsAutoPlay);
    return {
      provider,
      baseUrl,
      model,
      defaultVoice,
      speed,
      voiceMode,
      autoPlay,
      hasApiKey: Boolean(memoryKey),
      presets: TTS_PROVIDER_PRESETS,
    };
  }

  function updateSettings(input = {}) {
    const current = readRawSettings();
    const next = {};
    let provider = current.provider;
    if ('provider' in input) {
      const p = String(input.provider || '').trim();
      if (!VALID_PROVIDERS.includes(p)) throw new AppError('不支持的语音服务商类型。', 400);
      provider = p;
      next.ttsProvider = p;
    }
    if ('baseUrl' in input) {
      const url = validateTtsUrl(input.baseUrl);
      next.ttsBaseUrl = url || TTS_PROVIDER_PRESETS[provider].baseUrl;
    } else if ('provider' in input && !('baseUrl' in input)) {
      next.ttsBaseUrl = TTS_PROVIDER_PRESETS[provider].baseUrl;
    }
    if ('model' in input) {
      const m = String(input.model || '').trim();
      if (m.length > 160) throw new AppError('语音模型名称过长。', 400);
      next.ttsModel = m;
    }
    if ('defaultVoice' in input) {
      const v = String(input.defaultVoice || '').trim();
      if (v.length > 240) throw new AppError('默认音色 ID 过长。', 400);
      next.ttsDefaultVoice = v;
    }
    if ('speed' in input) {
      const sp = Number(input.speed);
      if (!Number.isFinite(sp) || sp < 0.5 || sp > 2.0) throw new AppError('语速须在 0.5～2.0 之间。', 400);
      next.ttsSpeed = Number(sp.toFixed(2));
    }
    if ('voiceMode' in input) {
      const vm = String(input.voiceMode || '').trim();
      if (!VALID_VOICE_MODES.includes(vm)) throw new AppError('语音模式无效（仅支持 normal 或 voice_only）。', 400);
      next.ttsVoiceMode = vm;
    }
    if ('autoPlay' in input) {
      next.ttsAutoPlay = Boolean(input.autoPlay);
    }
    if (input.clearApiKey) {
      memoryKey = '';
      keyStore?.write('');
    } else if (typeof input.apiKey === 'string' && input.apiKey.trim()) {
      const cleanKey = input.apiKey.trim();
      if (cleanKey.length > 2000) throw new AppError('TTS API Key 过长。', 400);
      memoryKey = cleanKey;
      keyStore?.write(cleanKey);
    }
    if (Object.keys(next).length) store.saveSettings(next);
    return readRawSettings();
  }

  async function synthesize({ text, voiceId = '', signal } = {}) {
    const cfg = readRawSettings();
    const spoken = sanitizeTextForSpeech(text);
    if (!spoken) throw new AppError('没有可供朗读的有效文字内容。', 400);
    const endpoint = validateTtsUrl(cfg.baseUrl);
    if (!endpoint) throw new AppError('请先在「设置 → 云端语音合成」配置接口地址。', 400);
    if (!memoryKey) throw new AppError('请先在「设置 → 云端语音合成」填写 TTS API Key。', 400);

    const effectiveVoice = String(voiceId || '').trim() || cfg.defaultVoice || TTS_PROVIDER_PRESETS[cfg.provider].defaultVoice;
    if (!effectiveVoice && cfg.provider !== 'fish') {
      throw new AppError('请先在「人设编辑」或「设置 → 云端语音合成」填写复刻音色 ID（voiceId）。', 400);
    }

    const headers = {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${memoryKey}`,
    };
    let body;
    if (cfg.provider === 'minimax') {
      body = {
        model: cfg.model || 'speech-02-hd',
        text: spoken,
        stream: false,
        output_format: 'hex',
        voice_setting: {
          voice_id: effectiveVoice,
          speed: cfg.speed,
        },
        audio_setting: {
          sample_rate: 32000,
          bitrate: 128000,
          format: 'mp3',
          channel: 1,
        },
      };
    } else if (cfg.provider === 'fish') {
      if (cfg.model) headers.model = cfg.model;
      body = {
        text: spoken,
        format: 'mp3',
        mp3_bitrate: 128,
        ...(effectiveVoice ? { reference_id: effectiveVoice } : {}),
      };
    } else {
      // siliconflow & openai compatible /v1/audio/speech
      body = {
        model: cfg.model || TTS_PROVIDER_PRESETS[cfg.provider].model,
        input: spoken,
        voice: effectiveVoice,
        response_format: 'mp3',
        speed: cfg.speed,
      };
    }

    let upstream;
    try {
      upstream = await fetchImpl(endpoint, {
        method: 'POST',
        headers,
        body: JSON.stringify(body),
        signal,
      });
    } catch (err) {
      if (signal?.aborted || err?.name === 'AbortError') throw new AppError('语音合成已取消。', 499);
      throw new AppError(`无法连接云端语音服务：${err?.message || '网络异常'}`, 502);
    }

    if (!upstream.ok) {
      const errText = await upstream.text().catch(() => '');
      const snippet = redactTtsSecrets(errText, memoryKey).replace(/\s+/g, ' ').trim().slice(0, 180);
      throw new AppError(`云端语音合成失败（HTTP ${upstream.status}）${snippet ? `：${snippet}` : ''}`, 502);
    }

    if (cfg.provider === 'minimax') {
      let parsed;
      try {
        parsed = await upstream.json();
      } catch {
        throw new AppError('MiniMax 语音接口返回格式异常。', 502);
      }
      const code = parsed?.base_resp?.status_code;
      if (code !== undefined && code !== 0) {
        throw new AppError(`MiniMax 语音合成失败：${parsed?.base_resp?.status_msg || `错误码 ${code}`}`, 502);
      }
      const hexAudio = parsed?.data?.audio;
      if (typeof hexAudio !== 'string' || hexAudio.length < 16) {
        throw new AppError('MiniMax 语音接口未返回有效音频数据。', 502);
      }
      const audioBuf = Buffer.from(hexAudio, 'hex');
      if (!audioBuf.length) throw new AppError('MiniMax 音频解码失败。', 502);
      return { data: audioBuf, mime: 'audio/mpeg' };
    }

    const contentType = String(upstream.headers.get('content-type') || 'audio/mpeg').toLowerCase();
    if (contentType.includes('application/json')) {
      const errJson = await upstream.text().catch(() => '');
      throw new AppError(`云端语音服务返回错误：${redactTtsSecrets(errJson, memoryKey).slice(0, 180)}`, 502);
    }
    const audioBuf = Buffer.from(await upstream.arrayBuffer());
    if (!audioBuf.length) throw new AppError('云端语音服务返回了空音频。', 502);
    const mime = contentType.includes('wav') ? 'audio/wav'
      : contentType.includes('ogg') ? 'audio/ogg'
      : contentType.includes('opus') ? 'audio/ogg'
      : 'audio/mpeg';
    return { data: audioBuf, mime };
  }

  return {
    settings: readRawSettings,
    updateSettings,
    synthesize,
  };
}
