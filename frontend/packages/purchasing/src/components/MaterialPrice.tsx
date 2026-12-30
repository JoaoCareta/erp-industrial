import React, { useId, useState } from "react";
import {
  isCalculated,
  priceField,
  priceInUseText,
  priceSavedText,
  type PriceInUse,
  type SavedPrice,
} from "@erp/shared/domain/priceInUse";
import { moneyValue } from "@erp/shared/format/money";
import { useAllowed, useApi } from "@erp/shared/session/PlantSession";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import { formText } from "@erp/shared/ui/forms";
import { saveMaterialPrice } from "../api";

type Props = { materialId: string; unitId: string; unit: string; price: PriceInUse | null; saved: () => void };
/** A confirmação guarda o preço que o servidor devolveu ([about]): ela só vale enquanto ele é o preço em uso. */
type Status = { ok: false; text: string } | { ok: true; text: string; about: SavedPrice } | null;

/**
 * Preço em uso da matéria-prima, com a origem. Quem registra compras e vê os preços digita outro, a partir do preço em uso que
 * o campo já mostra (para não parecer que o preço não foi salvo): ele vale até uma compra
 * com data do mesmo dia ou de depois (a data da compra, não a do registro); no mesmo dia, vale a compra. O produto intermediário com ficha publicada tem o custo calculado pela
 * ficha e não oferece alterar o preço.
 */
export function MaterialPrice({ materialId, unitId, unit, price, saved }: Readonly<Props>) {
  const api = useApi();
  const canWrite = useAllowed("purchases.write.unit", "purchases.write");
  const [status, setStatus] = useState<Status>(null);
  const [busy, setBusy] = useState(false);
  const errorId = useId();
  const refused = status?.ok === false;
  async function save(form: HTMLFormElement) {
    const text = moneyValue(formText(new FormData(form), "unitPrice"));
    if (text === "") return setStatus({ ok: false, text: "Informe o preço por unidade." });
    setBusy(true);
    setStatus(null);
    try {
      const about = await saveMaterialPrice(api, materialId, unitId, text);
      setStatus({ ok: true, text: priceSavedText(about), about });
      saved();
    } catch (error) {
      setStatus({ ok: false, text: (error as Error).message || "Não foi possível salvar o preço." });
    } finally {
      setBusy(false);
    }
  }
  return (
    <>
      <p>Preço em uso: {priceInUseText(price, unit)}</p>
      {canWrite && !isCalculated(price) && (
        <details className="action-disclosure">
          <summary>Alterar preço</summary>
          <form
            onSubmit={(e) => {
              e.preventDefault();
              void save(e.currentTarget);
            }}
          >
            <fieldset disabled={busy}>
              <div className="row pricing-fields">
                <label>
                  Preço por unidade (R$ por {unit})
                  {/* A recusa marca o campo, como as outras de Compras (Terceiro dia, T1-10). */}
                  <AmountInput
                    name="unitPrice"
                    defaultValue={priceField(price)}
                    aria-invalid={refused}
                    aria-describedby={refused ? errorId : undefined}
                  />
                </label>
                <button type="submit" value="save">
                  Salvar preço
                </button>
              </div>
              {refused && (
                <p id={errorId} role="alert" className="field-error price-refusal">
                  {status.text}
                </p>
              )}
              <p>Vale até uma compra com data do mesmo dia ou de depois; no mesmo dia, vale a compra.</p>
            </fieldset>
          </form>
        </details>
      )}
      {/* Mudou o preço em uso (a compra estornada, outra compra), a confirmação fica velha e sai. */}
      {status?.ok && priceInUseText(status.about, unit) === priceInUseText(price, unit) && (
        <output>{status.text}</output>
      )}
    </>
  );
}
