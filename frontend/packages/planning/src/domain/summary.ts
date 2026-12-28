import { counted } from "@erp/shared/domain/plural";
import { AREAS, AREA_ORDER, pendingOf, type FortnightArea, type FortnightView } from "./fortnight";

/** O nome da área no singular e no plural, para contar: "2 matérias-primas". */
const COUNTED: Record<FortnightArea, [string, string]> = {
  materials: ["matéria-prima", "matérias-primas"],
  intermediateProducts: ["produto intermediário", "produtos intermediários"],
  parts: ["peça", "peças"],
  products: ["produto", "produtos"],
  bundles: ["kit", "kits"],
};

/** A quinzena numa frase: "2 matérias-primas a comprar e 1 peça a produzir. O resto está em dia." */
export function fortnightSummary(view: FortnightView): string {
  const asked = AREA_ORDER.flatMap((area) => {
    const pending = pendingOf(view[area]).length;
    return pending ? counted(pending, ...COUNTED[area]) + " " + AREAS[area].pending : [];
  });
  if (!asked.length) return "Tudo em dia: nada a comprar, produzir ou montar.";
  const calm = AREA_ORDER.some((area) => pendingOf(view[area]).length < view[area].length);
  return new Intl.ListFormat("pt-BR").format(asked) + "." + (calm ? " O resto está em dia." : "");
}
