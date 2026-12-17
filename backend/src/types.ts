import type { OAuthHelpers } from '@cloudflare/workers-oauth-provider';

export type Bindings = {
  DB: D1Database;
  /** OAuth grants, clients and tokens for the Claude connector. */
  OAUTH_KV: KVNamespace;
  /** Injected by the OAuth provider before any handler runs. */
  OAUTH_PROVIDER: OAuthHelpers;
  /** Canonical public origin, e.g. https://api.example.com. Defaults to the request origin. */
  PUBLIC_BASE_URL?: string;
  /** Household UTC offset for connector periods, e.g. +05:30. */
  HOUSEHOLD_UTC_OFFSET?: string;
  APP_MIN_VERSION_CODE?: string;
  APP_LATEST_VERSION_CODE?: string;
  APP_LATEST_VERSION_NAME?: string;
  JWT_SECRET: string;
  ACCESS_TOKEN_TTL_SECONDS?: string;
  /** Workers AI: translation and Clairic extraction for voice input. */
  AI: Ai;
  /** ElevenLabs speech-to-text. Voice input answers 503 until this secret is set. */
  ELEVENLABS_API_KEY?: string;
  /** "true" sends enable_logging=false (ElevenLabs zero retention, enterprise accounts only). */
  ELEVENLABS_ZERO_RETENTION?: string;
  /** ElevenLabs model, default scribe_v2. */
  VOICE_STT_MODEL?: string;
  /** Workers AI model that rewrites a non-English transcript in English. */
  VOICE_TRANSLATE_MODEL?: string;
};

export type AuthUser = { userId: string; deviceId: string };
export type Variables = { auth: AuthUser };

export type SyncEntity = 'transaction' | 'category' | 'account' | 'merchant_rule';
export type SyncChange = {
  entity: SyncEntity;
  operation: 'UPSERT' | 'DELETE';
  data: Record<string, unknown>;
};

