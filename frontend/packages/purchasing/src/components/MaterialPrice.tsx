import React, { useState } from "react";
import { isCalculated, priceInUseText, priceSavedText, type PriceInUse } from "@erp/shared/domain/priceInUse";
import { moneyValue } from "@erp/shared/format/money";
import { useAllowed, useApi } from "@erp/shared/session/PlantSession";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import { formText } from "@erp/shared/ui/forms";
import { saveMaterialPrice } from "../api";

type Props = { materialId: string; unit: string; price: PriceInUse | null; saved: () => void };
type Status = { ok: boolean; text: string } | null;

/**
 * Preço em uso da matéria-prima, com a origem. Quem registra compras e vê os preços digita outro: ele vale até uma compra
 * com data do mesmo dia ou de depois (a data da compra, não a do registro); no mesmo dia, vale a compra. O subproduto com ficha publicada tem o custo calculado pela
 * ficha e não oferece alterar o preço.
 */
export function MaterialPrice({ materialId, unit, price, saved }: Readonly<Props>) {
  const api = useApi();
  const canWrite = useAllowed("purchases.write.unit", "purchases.write");
  const [status, setStatus] = useState<Status>(null);
  const [busy, setBusy] = useState(false);
  async function save(form: HTMLFormElement) {
    const text = moneyValue(formText(new FormData(form), "unitPrice"));
    if (text === "") return setStatus({ ok: false, text: "Informe o preço por unidade." });
    setBusy(true);
    setStatus(null);
    try {
      setStatus({ ok: true, text: priceSavedText(await saveMaterialPrice(api, materialId, text)) });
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
        <details>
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
                  <AmountInput name="unitPrice" />
                </label>
                <button type="submit">Salvar preço</button>
              </div>
              <p>Vale até uma compra com data do mesmo dia ou de depois; no mesmo dia, vale a compra.</p>
            </fieldset>
          </form>
        </details>
      )}
      {status && (status.ok ? <output>{status.text}</output> : <p role="alert">{status.text}</p>)}
    </>
  );
}
