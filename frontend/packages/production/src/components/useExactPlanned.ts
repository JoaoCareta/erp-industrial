import { useEffect, useState } from "react";
import { useApi } from "@erp/shared/session/PlantSession";
import { productionPaths } from "../api";
import type { PlannedMaterial } from "../domain/execution";

/** A pausa na digitação antes de consultar o previsto exato: uma consulta por pausa, não por tecla. */
const PAUSE_MS = 400;

/** As peças digitadas numa etapa: concluídas e perdidas. */
type Counted = { orderId: string; pieceIndex: number; stepIndex: number; quantity: number; lost: number };

/**
 * O previsto exato do servidor para [quantity] concluídas e [lost] perdidas na etapa (Economia), por material, ou `null`
 * enquanto consulta, sem rede ou sem peças: aí a tela mostra o estimado. Sem [enabled] (etapa sem material), não consulta.
 */
export function useExactPlanned(at: Counted, enabled: boolean): Record<string, string> | null {
  const { orderId, pieceIndex, stepIndex, quantity, lost } = at;
  const api = useApi();
  const key = [orderId, pieceIndex, stepIndex, quantity, lost].join("|");
  const [exact, setExact] = useState<{ key: string; planned: Record<string, string> } | null>(null);
  useEffect(() => {
    if (!enabled || quantity + lost < 1) return;
    const controller = new AbortController();
    const path = productionPaths.plannedMaterials(orderId, { pieceIndex, stepIndex, quantity, lost });
    const timer = setTimeout(() => {
      api<PlannedMaterial[]>(path, "GET", undefined, controller.signal)
        .then((list) => setExact({ key, planned: Object.fromEntries(list.map((m) => [m.materialId, m.quantity])) }))
        .catch(() => undefined);
    }, PAUSE_MS);
    return () => {
      clearTimeout(timer);
      controller.abort();
    };
  }, [api, key, enabled, orderId, pieceIndex, stepIndex, quantity, lost]);
  return exact?.key === key ? exact.planned : null;
}
