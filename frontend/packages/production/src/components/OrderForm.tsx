import React, { useId, useState } from "react";
import { integerFormat } from "@erp/shared/format/quantity";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { productionPaths } from "../api";
import {
  initialChoice,
  LOT_MAX,
  missing,
  publishedChoices,
  validLot,
  type CreateOrder,
  type MaterialAvailability,
  type OrderStart,
  type PublishedProduct,
} from "../domain/order";
import { FieldError, ProductionError, refusedField } from "./common";
import { PreviewMaterials } from "./OrderMaterials";
import { ShortageNotice } from "./ShortageNotice";

/** O necessário e o disponível de hoje para a ficha e o lote escolhidos, com o mesmo aviso de falta da OS. */
function MaterialPreview({ path }: Readonly<{ path: string }>) {
  const preview = useRead<MaterialAvailability[]>(useApi(), path);
  if (preview.refusal !== null) return <ReadError retry={preview.reload} refusal={preview.refusal} />;
  if (preview.value === "error") return <ProductionError retry={preview.reload} part="os materiais desta OS" />;
  if (!preview.value) return <StatusLine>Consultando materiais…</StatusLine>;
  if (!preview.value.length) return <p>Esta ficha não exige reserva de material.</p>;
  return (
    <>
      <ShortageNotice items={missing(preview.value)} actions={false} />
      <h2>Materiais para este lote</h2>
      <PreviewMaterials rows={preview.value} />
    </>
  );
}

type Choice = { productId: string; version: string; quantity: string };

/** O que falta em cada campo, todos de uma vez; o lote digitado fora da faixa diz a frase sem esperar o envio. */
function refusals({ productId, quantity }: Choice, unit: string, tried: boolean) {
  const invalid = quantity === "" ? tried : !validLot(quantity);
  return {
    product: tried && !productId ? "Escolha o produto." : undefined,
    quantity: invalid ? "Informe de 1 a " + integerFormat.format(LOT_MAX) + " " + unit + " na OS." : undefined,
  };
}

type Props = {
  published: PublishedProduct[];
  start?: OrderStart;
  save: (data: CreateOrder, productName: string, unit?: string) => void;
};

/** Produto, versão da ficha (a última, até a pessoa trocar) e lote; abre com os de [start] (composição, 6.3) ou em branco. */
export function OrderForm({ published, start, save }: Readonly<Props>) {
  const [choice, setChoice] = useState<Choice>(() => initialChoice(published, start));
  const [tried, setTried] = useState(false);
  const errorId = useId();
  const { productId, version, quantity } = choice;
  const { products, revisions } = publishedChoices(published, productId);
  const selected = revisions.find((p) => p.version === Number(version));
  const outputUnit = selected?.outputUnitCode;
  const refused = refusals(choice, outputUnit ?? "unidades", tried);
  const ids = { product: errorId + "product", quantity: errorId + "quantity" };
  function submit(e: React.SubmitEvent<HTMLFormElement>) {
    e.preventDefault();
    if (selected && validLot(quantity))
      return save(
        { productId, version: selected.version, quantity: Number(quantity) },
        selected.name,
        selected.outputUnitCode ?? undefined,
      );
    setTried(true);
    const first = e.currentTarget.elements.namedItem(selected ? "quantity" : "product");
    if (first instanceof HTMLElement) first.focus();
  }
  return (
    <section className="order-stage" aria-label="Dados da ordem">
      <form noValidate onSubmit={submit}>
        <div className="order-form">
          <div className="entry-field">
            <label>
              Produto{" "}
              <select
                name="product"
                value={productId}
                {...refusedField(ids.product, refused.product)}
                onChange={(e) => {
                  const latest = publishedChoices(published, e.target.value).revisions.at(0);
                  setChoice({ productId: e.target.value, version: String(latest?.version ?? ""), quantity });
                }}
              >
                <option value="">Escolha um produto</option>
                {products.map((p) => (
                  <option key={p.productId} value={p.productId}>
                    {p.code} · {p.name}
                  </option>
                ))}
              </select>
            </label>
            <FieldError id={ids.product} text={refused.product} />
          </div>
          <label>
            Versão da ficha{" "}
            <select
              value={version}
              disabled={!productId}
              onChange={(e) => setChoice({ ...choice, version: e.target.value })}
            >
              {!productId && <option value="">Escolha antes o produto</option>}
              {revisions.map((p) => (
                <option key={p.version} value={p.version}>
                  Ficha técnica V{p.version}
                </option>
              ))}
            </select>
          </label>
          <div className="entry-field">
            <label>
              {outputUnit ? "Quantidade a produzir (" + outputUnit + ")" : "Quantidade de unidades"}
              <input
                name="quantity"
                type="number"
                inputMode="numeric"
                min="1"
                max={LOT_MAX}
                step="1"
                value={quantity}
                {...refusedField(ids.quantity, refused.quantity)}
                onChange={(e) => setChoice({ ...choice, quantity: e.target.value })}
              />
            </label>
            <FieldError id={ids.quantity} text={refused.quantity} />
          </div>
        </div>
        <button type="submit">Criar OS</button>
      </form>
      {selected && validLot(quantity) && (
        <MaterialPreview path={productionPaths.preview(productId, selected.version, quantity)} />
      )}
    </section>
  );
}
