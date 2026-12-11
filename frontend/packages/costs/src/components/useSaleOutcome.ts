import { useEffect, useState } from "react";
import { useApi } from "@erp/shared/session/PlantSession";
import { saleOutcome, type SaleOutcome } from "../api";
import type { Channel } from "../domain/pricing";

const PENDING: SaleOutcome = {
  fees: { commission: null, fixed: null, payment: null, tax: null },
  total: null,
  net: null,
  margin: null,
};

/** Taxas, líquido e margem que o back calcula para o preço e o custo atuais; até a resposta chegar, nada aparece. */
export function useSaleOutcome(productId: string, channel: Channel, price: number | null, direct: string | null) {
  const api = useApi();
  const key = JSON.stringify([productId, channel.id, channel.rates, channel.fixedOverride, price, direct]);
  const [result, setResult] = useState<{ key: string; outcome: SaleOutcome }>();
  useEffect(() => {
    if (price === null) return;
    let current = true;
    const keep = (outcome: SaleOutcome) => {
      if (current) setResult({ key, outcome });
    };
    saleOutcome(api, productId, channel.id, { price, direct }).then(keep, () => keep(PENDING));
    return () => {
      current = false;
    };
  }, [api, key, productId, channel.id, price, direct]);
  return result?.key === key ? result.outcome : PENDING;
}
