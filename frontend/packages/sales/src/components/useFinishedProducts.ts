import { useState } from "react";
import { useLiveRefresh } from "@erp/shared/reads/useLiveRefresh";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { salesPaths, type FinishedProduct } from "../api";

/** De quanto em quanto tempo o estoque de acabados é relido enquanto a aba está visível. */
const REFRESH_MS = 30_000;

/**
 * O estoque de acabados, que limita a venda na tela: relê ao voltar o foco e a cada 30 s (Terceiro dia, Q1-07). Uma releitura
 * que falha não derruba o formulário: o último estoque lido fica até a próxima resposta.
 */
export function useFinishedProducts() {
  const api = useApi();
  const { revision } = useLiveRefresh(REFRESH_MS);
  const read = useRead<FinishedProduct[]>(api, salesPaths.products, revision);
  const [lastRead, setLastRead] = useState<FinishedProduct[] | null>(null);
  if (Array.isArray(read.value) && read.value !== lastRead) setLastRead(read.value);
  const value: FinishedProduct[] | "error" | null = read.value === "error" ? (lastRead ?? "error") : read.value;
  return { ...read, value };
}
