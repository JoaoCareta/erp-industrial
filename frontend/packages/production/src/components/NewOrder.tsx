import React, { useState } from "react";
import { refusalDetail } from "@erp/shared/api/http";
import { useIdempotentCommand } from "@erp/shared/commands/useIdempotentCommand";
import { integerFormat } from "@erp/shared/format/quantity";
import { routes } from "@erp/shared/navigation/routes";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useCommandKey, useNavigate } from "@erp/shared/session/PlantSession";
import { createOrder, productionPaths } from "../api";
import { parseCreate, type CreateIntent } from "../domain/intents";
import {
  initialChoice,
  LOT_MAX,
  validLot,
  lotUnit,
  publishedChoices,
  type CreateOrder,
  type MaterialAvailability,
  type OrderStart,
  type PublishedProduct,
} from "../domain/order";
import { BackToOrders, ProductionError } from "./common";
import { ShortageAlert } from "./OrderMaterials";
import { quiet } from "@erp/shared/ui/forms";
import { StatusLine } from "@erp/shared/ui/StatusLine";

/** Criação idempotente da OS: o identificador nasce no navegador e sobrevive a recarga até a confirmação. */
export function NewOrder({ start }: Readonly<{ start?: OrderStart }>) {
  const api = useApi();
  const navigate = useNavigate();
  const command = useIdempotentCommand(useCommandKey("production.create"), parseCreate);
  const [error, setError] = useState("");
  async function send(intent: CreateIntent) {
    setError("");
    const outcome = await command.submit(intent, (i) => createOrder(api, i));
    if (outcome.status === "confirmed") navigate(routes.order(outcome.result.id));
    else if (outcome.status === "refused")
      setError(
        "A OS foi recusada. " + refusalDetail(outcome.error, "Confira a ficha publicada e a quantidade de unidades."),
      );
    else if (outcome.status === "unconfirmed")
      setError("Não foi possível confirmar a criação. Reenvie a mesma OS para consultar o resultado.");
  }
  const { pending, busy } = command;
  return (
    <div className="order-new">
      <BackToOrders disabled={busy} />
      <h1>Nova ordem de produção</h1>
      {error && <p role="alert">{error}</p>}
      {pending ? (
        <section className="order-stage" aria-label="Criação pendente">
          <h2>{pending.productName}</h2>
          <p>
            Ficha técnica V{pending.data.version} · {integerFormat.format(pending.data.quantity)}{" "}
            {pending.unit ?? lotUnit({ quantity: pending.data.quantity })}
          </p>
          <button className="order-action" type="button" disabled={busy} onClick={() => void send(pending)}>
            {busy ? "Criando OS…" : "Reenviar criação"}
          </button>
        </section>
      ) : (
        <CreateForm
          start={start}
          save={(data, productName, unit) => void send({ id: crypto.randomUUID(), data, productName, unit })}
        />
      )}
    </div>
  );
}

/**
 * O mesmo aviso de falta da OS, antes de criá-la: a versão e o lote escolhidos contra o saldo livre de hoje. O lote fora de 1
 * a [LOT_MAX] e a recusa do servidor aparecem junto do campo, no lugar do aviso.
 */
function ShortagePreview({
  productId,
  version,
  quantity,
  unit,
}: Readonly<{ productId: string; version: number; quantity: string; unit: string }>) {
  const valid = validLot(quantity);
  const preview = useRead<MaterialAvailability[]>(
    useApi(),
    valid ? productionPaths.preview(productId, version, quantity) : null,
  );
  if (quantity && !valid)
    return <p role="alert">{"Informe de 1 a " + integerFormat.format(LOT_MAX) + " " + unit + " na OS."}</p>;
  if (preview.refusal) return <p role="alert">{preview.refusal}</p>;
  return <ShortageAlert rows={preview.value} />;
}

type Save = (data: CreateOrder, productName: string, unit?: string) => void;

function CreateForm({ start, save }: Readonly<{ start?: OrderStart; save: Save }>) {
  const catalog = useRead<PublishedProduct[]>(useApi(), productionPaths.products);
  if (catalog.value === "error") return <ProductionError retry={catalog.reload} />;
  if (!catalog.value) return <StatusLine>Carregando fichas publicadas…</StatusLine>;
  if (!catalog.value.length)
    return (
      <p className="order-empty">
        Nenhuma ficha publicada nesta unidade. Publique uma ficha na Engenharia para criar uma OS.
      </p>
    );
  return <OrderForm published={catalog.value} start={start} save={save} />;
}

/** Os campos abrem com o produto, a última versão e a quantidade de [start] (composição, 6.3), ou em branco. */
function OrderForm({
  published,
  start,
  save,
}: Readonly<{ published: PublishedProduct[]; start?: OrderStart; save: Save }>) {
  const initial = initialChoice(published, start);
  const [productId, setProductId] = useState(initial.productId);
  const [version, setVersion] = useState(initial.version);
  const [quantity, setQuantity] = useState(initial.quantity);
  const { products, revisions } = publishedChoices(published, productId);
  const selected = revisions.find((p) => p.version === Number(version));
  const outputUnit = selected?.outputUnitCode;
  // Terceiro dia, Q2-05: a frase do lote fora da faixa é da tela (ShortagePreview), e a bolha do navegador não a cobre.
  const invalid = quantity !== "" && !validLot(quantity);
  return (
    <section className="order-stage">
      <h2>Dados da ordem</h2>
      <form
        className="order-form"
        onSubmit={(e) => {
          e.preventDefault();
          if (selected && validLot(quantity))
            save(
              { productId, version: selected.version, quantity: Number(quantity) },
              selected.name,
              selected.outputUnitCode ?? undefined,
            );
        }}
      >
        <label>
          Produto{" "}
          <select
            required
            value={productId}
            onChange={(e) => {
              setProductId(e.target.value);
              setVersion("");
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
        <label>
          Versão da ficha{" "}
          <select required value={version} disabled={!productId} onChange={(e) => setVersion(e.target.value)}>
            <option value="">Escolha uma versão</option>
            {revisions.map((p) => (
              <option key={p.version} value={p.version}>
                Ficha técnica V{p.version}
              </option>
            ))}
          </select>
        </label>
        <label>
          {outputUnit ? "Quantidade a produzir (" + outputUnit + ")" : "Quantidade de unidades"}
          <input
            type="number"
            inputMode="numeric"
            min="1"
            max={LOT_MAX}
            step="1"
            required
            value={quantity}
            aria-invalid={invalid || undefined}
            onInvalid={quiet(invalid && !!selected)}
            onChange={(e) => setQuantity(e.target.value)}
          />
        </label>
        {selected && (
          <ShortagePreview
            productId={productId}
            version={selected.version}
            quantity={quantity}
            unit={outputUnit ?? "unidades"}
          />
        )}
        <button type="submit" disabled={!version}>
          Criar OS
        </button>
      </form>
    </section>
  );
}
