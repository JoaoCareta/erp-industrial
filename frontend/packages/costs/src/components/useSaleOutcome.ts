import { useEffect, useState } from "react";
import { readRefusal } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { saleOutcome, type SaleOutcome } from "../api";
import type { Channel } from "../domain/pricing";

const PENDING: SaleOutcome = {
  fees: { commission: null, fixed: null, payment: null, tax: null },
  total: null,
  net: null,
  margin: null,
};

/** A falha do cálculo: o motivo, quando o servidor recusou, e a nova tentativa. */
export type OutcomeFailure = { refusal: string | null; retry: () => void };

/** Taxas, líquido e margem que o back calcula para o preço e o custo atuais; até a resposta chegar, nada aparece. */
export function useSaleOutcome(productId: string, channel: Channel, price: number | null, direct: string | null) {
  const api = useApi();
  const [attempt, setAttempt] = useState(0);
  const key = JSON.stringify([productId, channel.id, channel.rates, channel.fixedOverride, price, direct, attempt]);
  const [result, setResult] = useState<{ key: string; outcome: SaleOutcome; failure?: OutcomeFailure }>();
  useEffect(() => {
    if (price === null) return;
    let current = true;
    const keep = (outcome: SaleOutcome, failure?: OutcomeFailure) => {
      if (current) setResult({ key, outcome, failure });
    };
    saleOutcome(api, productId, channel.id, { price, direct }).then(keep, (error: unknown) =>
      keep(PENDING, { refusal: readRefusal(error), retry: () => setAttempt((n) => n + 1) }),
    );
    return () => {
      current = false;
    };
  }, [api, key, productId, channel.id, price, direct]);
  return result?.key === key ? result : { outcome: PENDING, failure: undefined };
}
