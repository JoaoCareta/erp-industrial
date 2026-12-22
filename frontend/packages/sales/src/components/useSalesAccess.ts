import { useAllowed } from "@erp/shared/session/PlantSession";

/** Vender exige escrita e leitura de vendas; a inspeção física pede o estoque de acabados. */
export function useSalesAccess() {
  const write = useAllowed("sales.write.unit", "sales.write");
  const read = useAllowed("sales.unit", "sales.read");
  const stock = useAllowed("sales.stock.unit", "stock.write");
  return { canSell: write && read, canInspect: stock };
}
