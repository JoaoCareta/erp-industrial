import { JsonDecimal } from "../domain/decimal";
import type { components } from "./schema";
import { untilAborted, withSignals } from "./signals";

/** Porta de saída única para o backend. Os caminhos são relativos a `/api/` ou ao prefixo da unidade. */
export type ApiClient = <T = unknown>(
  path: string,
  method?: string,
  body?: unknown,
  signal?: AbortSignal,
) => Promise<T>;

/** Status HTTP que a tela trata pelo nome. */
export const Status = {
  BAD_REQUEST: 400,
  UNAUTHORIZED: 401,
  FORBIDDEN: 403,
  NOT_FOUND: 404,
  CONFLICT: 409,
  UNPROCESSABLE: 422,
  UNAVAILABLE: 503,
} as const;

const defaultMessages: Record<number, string> = {
  [Status.UNAUTHORIZED]: "Entre novamente.",
  [Status.FORBIDDEN]: "Acesso negado.",
};

/**
 * Falha HTTP com o status e, quando o servidor envia `{"error": ...}`, a mensagem do domínio.
 * O 403 chega sem corpo: o servidor não revela se a unidade, o recurso ou a ação existem.
 */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly serverMessage?: string,
  ) {
    super(serverMessage ?? defaultMessages[status] ?? "Operação indisponível.");
  }

  /** O servidor avaliou o comando e não vai aceitá-lo com os mesmos dados. Reenviar não adianta. */
  get refused(): boolean {
    const refusals: number[] = [
      Status.BAD_REQUEST,
      Status.FORBIDDEN,
      Status.NOT_FOUND,
      Status.CONFLICT,
      Status.UNPROCESSABLE,
    ];
    return refusals.includes(this.status);
  }
}

/** O cadastro ou o estado mudou no servidor: vale reler o que a tela mostra. */
export const isConflict = (error: unknown) => error instanceof ApiError && error.status === Status.CONFLICT;

/** Texto de recusa: a mensagem do domínio quando existe, senão a orientação da tela. */
export function refusalDetail(error: ApiError, fallback: string): string {
  return error.serverMessage ?? fallback;
}

const decimalMarker = "\u0000decimal:";

/** Serializa decimais como números JSON sem passar por ponto flutuante. O texto já foi validado pela regex única. */
export function toJson(body: unknown): string {
  const text = JSON.stringify(body, (_, value: unknown) =>
    value instanceof JsonDecimal ? decimalMarker + value.text : value,
  );
  return text.replace(/"\\u0000decimal:([0-9.]+)"/g, "$1");
}

/**
 * Só o corpo do contrato (`{"error": "..."}`) traz mensagem do domínio. O corpo padrão do servidor
 * (`{"status":403,"error":"Forbidden","path":...}`) traz apenas a frase do status e é ignorado.
 */
async function serverMessage(response: Response): Promise<string | undefined> {
  try {
    const body = (await response.json()) as Record<string, unknown> | null;
    const contract = body !== null && typeof body === "object" && Object.keys(body).join() === "error";
    return contract && typeof body.error === "string" ? body.error : undefined;
  } catch {
    return undefined;
  }
}

/**
 * Endereço do pedido, sempre na própria origem e dentro de `/api/`. Um id com `..` (mesmo codificado) vira 400 aqui,
 * sem sair do navegador.
 */
export function apiUrl(path: string): string {
  const url = new URL("/api/" + path, window.location.origin);
  if (
    url.origin !== window.location.origin ||
    !url.pathname.startsWith("/api/") ||
    /\.\.|%2e/i.test(path.split("?")[0] ?? "")
  ) {
    throw new ApiError(Status.BAD_REQUEST, "Endereço inválido.");
  }
  return url.pathname + url.search;
}

/**
 * Quanto uma leitura espera pela resposta, contando a renovação do login. Passa da maior espera que o servidor faz de propósito
 * (os 25 s de `dashboard/changes`): a resposta retida no caminho vira falha, e a tela oferece "Tentar novamente" (achado 6 do
 * manual). A gravação enviada não tem limite: sem a resposta, a pessoa não saberia se o comando valeu. Só a espera do login,
 * antes do envio, tem.
 */
const WAIT_LIMIT_MS = 30_000;
const TOO_LATE = "O servidor demorou a responder. Tente novamente.";
const NO_CONNECTION = "Sem conexão com o servidor.";
const NOT_SENT = "Sem conexão com o servidor: nada foi enviado agora. Tente de novo.";

/** A gravação que parou antes do envio. Não é recusa do servidor: a chave do comando continua a mesma na nova tentativa. */
class NotSentError extends ApiError {
  constructor() {
    super(Status.UNAVAILABLE, NOT_SENT);
  }
}

/** O que dizer da gravação sem resposta: que nada foi enviado, quando é certo; senão, a orientação da tela. */
export function unansweredText(error: unknown, fallback: string): string {
  return error instanceof NotSentError ? error.message : fallback;
}

/** Faz [work] com o limite de espera, somado ao cancelamento da tela ([screen]). */
async function withinLimit<T>(work: (signal: AbortSignal) => Promise<T>, screen?: AbortSignal): Promise<T> {
  const limit = AbortSignal.timeout(WAIT_LIMIT_MS);
  try {
    return await withSignals([screen, limit], work);
  } catch (error) {
    if (limit.aborted && !screen?.aborted) throw new ApiError(Status.UNAVAILABLE, TOO_LATE);
    throw error;
  }
}

type Session = {
  /** O token em dia. Rejeita com `ApiError` 401 quando a sessão acabou; qualquer outra falha é da rede e passa sozinha. */
  token: () => Promise<string>;
  /** Chamado em 401 e 403: a sessão ou as permissões mudaram e o contexto deve ser relido. */
  onAccessLost: (path: string) => void;
};

export function createHttpClient({ token, onAccessLost }: Session): ApiClient {
  async function bearer(path: string, signal: AbortSignal): Promise<string> {
    try {
      return await untilAborted(token(), signal);
    } catch (error) {
      signal.throwIfAborted();
      if (!(error instanceof ApiError) || error.status !== Status.UNAUTHORIZED)
        throw new ApiError(Status.UNAVAILABLE, NO_CONNECTION);
      onAccessLost(path);
      throw error;
    }
  }
  async function send<T>(path: string, init: RequestInit, credential: string): Promise<T> {
    const { signal } = init;
    signal?.throwIfAborted();
    const response = await fetch(apiUrl(path), {
      ...init,
      cache: "no-store",
      headers: { Authorization: "Bearer " + credential, "Content-Type": "application/json" },
    });
    // A resposta de uma tela já desmontada não altera a sessão nem o estado.
    signal?.throwIfAborted();
    if (!response.ok) {
      if (response.status === Status.UNAUTHORIZED || response.status === Status.FORBIDDEN) onAccessLost(path);
      throw new ApiError(response.status, await serverMessage(response));
    }
    const text = await response.text();
    return (text ? JSON.parse(text) : undefined) as T;
  }
  async function write<T>(path: string, method: string, body?: unknown, signal?: AbortSignal): Promise<T> {
    let credential: string;
    try {
      credential = await withinLimit((limited) => bearer(path, limited), signal);
    } catch (error) {
      if (error instanceof ApiError && error.status === Status.UNAVAILABLE) throw new NotSentError();
      throw error;
    }
    return send<T>(path, { signal, method, body: body === undefined ? undefined : toJson(body) }, credential);
  }
  return <T>(path: string, method = "GET", body?: unknown, signal?: AbortSignal): Promise<T> =>
    method === "GET"
      ? withinLimit(async (limited) => send<T>(path, { signal: limited, method }, await bearer(path, limited)), signal)
      : write<T>(path, method, body, signal);
}

/** Prefixa os caminhos com a unidade. */
export function plantClient(api: ApiClient, plantId: string): ApiClient {
  const prefix = "units/" + encodeURIComponent(plantId) + "/";
  return (path, method, body, signal) => api(prefix + path, method, body, signal);
}

/** Monta um caminho com segmentos codificados: `urlPath("production-orders", id, "release")`. */
export function urlPath(...segments: (string | number)[]): string {
  return segments.map((segment) => encodeURIComponent(String(segment))).join("/");
}

export type Tenant = components["schemas"]["TenantLogin"];

/**
 * Empresa do endereço aberto (login por cliente, fase 3): a tela entra no realm dela, sem realm fixo no build.
 * É a única leitura antes do login. Devolve nulo quando o endereço não é de nenhuma empresa.
 */
export async function loadTenant(get: typeof fetch = fetch): Promise<Tenant | null> {
  const response = await get(apiUrl("tenant"), { headers: { Accept: "application/json" } });
  if (response.status === Status.NOT_FOUND) return null;
  if (!response.ok) throw new Error("Empresa indisponível.");
  return (await response.json()) as Tenant;
}
