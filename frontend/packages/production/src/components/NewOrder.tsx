import React, { useState } from "react";
import { refusalDetail } from "@erp/shared/api/http";
import { INT_MAX } from "@erp/shared/commands/intent";
import { useIdempotentCommand } from "@erp/shared/commands/useIdempotentCommand";
import { integerFormat } from "@erp/shared/format/quantity";
import { routes } from "@erp/shared/navigation/routes";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useCommandKey, useNavigate } from "@erp/shared/session/PlantSession";
import { createOrder, productionPaths } from "../api";
import { parseCreate, type CreateIntent } from "../domain/intents";
import {
  initialChoice,
  lotUnit,
  publishedChoices,
  type CreateOrder,
  type MaterialAvailability,
  type OrderStart,
  type PublishedProduct,
} from "../domain/order";
import { BackToOrders, ProductionError } from "./common";
import { ShortageAlert } from "./OrderMaterials";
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
        "A OS foi recusada. " + refusalDetail(outcome.error, "Confira a ficha publicada e a quantidade de kits."),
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
            Ficha técnica v{pending.data.version} · {integerFormat.format(pending.data.quantity)}{" "}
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

/** O mesmo aviso de falta da OS, antes de criá-la: a versão e o lote escolhidos contra o saldo livre de hoje. */
function ShortagePreview({
  productId,
  version,
  quantity,
}: Readonly<{ productId: string; version: number; quantity: string }>) {
  const lot = Number(quantity);
  const valid = Number.isInteger(lot) && lot >= 1 && lot <= INT_MAX;
  const preview = useRead<MaterialAvailability[]>(
    useApi(),
    valid ? productionPaths.preview(productId, version, quantity) : null,
  );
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
  return (
    <section className="order-stage">
      <h2>Dados da ordem</h2>
      <form
        className="order-form"
        onSubmit={(e) => {
          e.preventDefault();
          if (selected)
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
                Ficha técnica v{p.version}
              </option>
            ))}
          </select>
        </label>
        <label>
          {outputUnit ? "Quantidade a produzir (" + outputUnit + ")" : "Quantidade de kits"}
          <input
            type="number"
            inputMode="numeric"
            min="1"
            max={INT_MAX}
            step="1"
            required
            value={quantity}
            onChange={(e) => setQuantity(e.target.value)}
          />
        </label>
        {selected && <ShortagePreview productId={productId} version={selected.version} quantity={quantity} />}
        <button type="submit" disabled={!version}>
          Criar OS
        </button>
      </form>
    </section>
  );
}
