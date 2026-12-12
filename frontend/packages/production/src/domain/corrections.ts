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

/**
 * A divergência aberta: a conferência segue com o que tinha, o saldo retém o que cobre da redução e diz o que falta para
 * conciliar; retido e falta somam a redução (R2-08).
 */
export function pendingText(correction: Pick<Correction, "prior" | "counted" | "missing">): string {
  const missing = Math.max(0, correction.missing);
  const retained = correction.prior - correction.counted - missing;
  const held =
    "A conferência segue com " +
    kits(correction.prior) +
    " até conciliar, e " +
    (retained > 0
      ? "a divergência retém " + kits(retained) + " do saldo do produto. "
      : "o saldo do produto não tem kit para a divergência reter. ");
  if (missing > 0) return held + lacking(missing) + " no saldo para conciliar.";
  return held + "O saldo já cobre a divergência: concilie.";
}

/** O que a conferência de kits acrescenta à confirmação quando a OS tem divergência aberta ([missing] nulo: nenhuma). */
export function receiptNote(missing: number | null | undefined): string {
  if (missing === null || missing === undefined) return "";
  if (missing > 0)
    return " A divergência aberta desta OS ainda retém os kits do produto. " + lacking(missing) + " para conciliar.";
  return " A entrada cobre a divergência aberta desta OS: concilie em Corrigir conferência.";
}
