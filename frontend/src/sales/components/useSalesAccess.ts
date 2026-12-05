import { useAllowed, usePermission } from "../../shared/session/PlantSession";

/**
 * Vender exige escrita e leitura de vendas; inventário inicial e inspeção física pedem o estoque de acabados; corrigir o
 * inventário inicial é só do administrador.
 */
export function useSalesAccess() {
  const write = useAllowed("sales.write.unit", "sales.write");
  const read = useAllowed("sales.unit", "sales.read");
  const stock = useAllowed("sales.stock.unit", "stock.write");
  return { canSell: write && read, canOpen: stock, canCorrectOpening: usePermission("admin.open") };
}
