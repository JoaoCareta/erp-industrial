/**
 * Roda [run] com um sinal que para no primeiro dos [signals] que parar, com o motivo dele, e solta os ouvintes no fim. Faz o
 * papel do `AbortSignal.any`, que falta em navegadores que o build ainda aceita (Safari e iOS antes do 17.4).
 */
export async function withSignals<T>(
  signals: (AbortSignal | undefined)[],
  run: (signal: AbortSignal) => Promise<T>,
): Promise<T> {
  const joined = new AbortController();
  const live = signals.filter((signal) => signal !== undefined);
  const stop = () => joined.abort(live.find((signal) => signal.aborted)?.reason);
  if (live.some((signal) => signal.aborted)) stop();
  for (const signal of live) signal.addEventListener("abort", stop);
  try {
    return await run(joined.signal);
  } finally {
    for (const signal of live) signal.removeEventListener("abort", stop);
  }
}

/** Espera [work], que não conhece sinal, só até [signal] parar. */
export function untilAborted<T>(work: Promise<T>, signal: AbortSignal): Promise<T> {
  return new Promise((resolve, reject) => {
    const stop = () => reject(signal.reason);
    if (signal.aborted) stop();
    signal.addEventListener("abort", stop);
    void work.then(resolve, reject).finally(() => signal.removeEventListener("abort", stop));
  });
}
