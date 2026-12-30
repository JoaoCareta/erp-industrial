import React from "react";
import { ReadError } from "../ui/ReadError";

type Read<T> = { value: T[] | "error" | null; reload: () => void; refusal?: string | null };

const NONE: never[] = [];

/**
 * As linhas de uma leitura junto com o aviso dela: a falha nunca passa por lista vazia. `rows` vem vazia enquanto carrega e
 * na falha; só na falha `problem` tem o que mostrar, com "Tentar novamente" refazendo só essa leitura.
 */
export function useRows<T>(read: Read<T>, message: string): { rows: T[]; problem: React.ReactNode } {
  if (read.value !== "error") return { rows: read.value ?? NONE, problem: null };
  return { rows: NONE, problem: <ReadError retry={read.reload} refusal={read.refusal} message={message} /> };
}
