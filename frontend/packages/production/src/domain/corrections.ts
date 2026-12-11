import { kits } from "@erp/shared/format/quantity";

/** Uma recontagem com a OS e o produto; [missing] são os kits que a divergência aberta ainda espera no saldo (A2-27). */
export type Correction = {
  id: string;
  orderId: string;
  orderNumber: number;
  productName: string;
  prior: number;
  counted: number;
  missing: number;
  state: string;
  reason: string;
};

/** "Falta 1 kit" ou "Faltam N kits". */
export const lacking = (count: number) => (count === 1 ? "Falta " : "Faltam ") + kits(count);

/** A divergência aberta: a conferência segue com o que tinha, o saldo retém a redução e diz o que falta para conciliar. */
export function pendingText(correction: Pick<Correction, "prior" | "counted" | "missing">): string {
  const held =
    "A conferência segue com " +
    kits(correction.prior) +
    " até conciliar, e a divergência retém " +
    kits(correction.prior - correction.counted) +
    " do saldo do produto. ";
  if (correction.missing > 0) return held + lacking(correction.missing) + " no saldo para conciliar.";
  return held + "O saldo já cobre a divergência: concilie.";
}

/** O que a conferência de kits acrescenta à confirmação quando a OS tem divergência aberta ([missing] nulo: nenhuma). */
export function receiptNote(missing: number | null | undefined): string {
  if (missing === null || missing === undefined) return "";
  if (missing > 0)
    return " A divergência aberta desta OS ainda retém os kits do produto. " + lacking(missing) + " para conciliar.";
  return " A entrada cobre a divergência aberta desta OS: concilie em Corrigir conferência.";
}
