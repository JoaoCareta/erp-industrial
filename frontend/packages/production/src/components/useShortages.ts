import { useRead } from "@erp/shared/reads/useRead";
import { useRows } from "@erp/shared/reads/useRows";
import { useApi } from "@erp/shared/session/PlantSession";
import { productionPaths } from "../api";
import { missing, releasedShortages, type MaterialAvailability, type Order } from "../domain/order";

/**
 * O disponível dos materiais da OS e o que falta: no rascunho, o que o saldo de hoje não cobre; na liberada com falta, o que a
 * liberação gravou.
 */
export function useShortages(order: Order) {
  const recorded = order.status === "released" ? (order.shortages ?? []) : [];
  const read = !order.partial && (order.status === "draft" ? order.materials.length > 0 : recorded.length > 0);
  const availability = useRead<MaterialAvailability[]>(useApi(), read ? productionPaths.materials(order.id) : null);
  const { rows: known, problem } = useRows(availability, "Não foi possível conferir a falta de materiais.");
  const rows = availability.value;
  if (order.status === "draft") return { rows, items: missing(known), problem };
  return { rows, items: rows === null ? [] : releasedShortages(recorded, rows), problem };
}
