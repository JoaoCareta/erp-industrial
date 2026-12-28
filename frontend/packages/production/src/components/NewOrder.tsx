import React, { useState } from "react";
import { refusalDetail, unansweredText } from "@erp/shared/api/http";
import { useIdempotentCommand } from "@erp/shared/commands/useIdempotentCommand";
import { integerFormat } from "@erp/shared/format/quantity";
import { routes } from "@erp/shared/navigation/routes";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useCommandKey, useNavigate } from "@erp/shared/session/PlantSession";
import { createOrder, productionPaths } from "../api";
import { parseCreate, type CreateIntent } from "../domain/intents";
import { lotUnit, type CreateOrder, type OrderStart, type PublishedProduct } from "../domain/order";
import { BackToOrders, ProductionError } from "./common";
import { OrderForm } from "./OrderForm";
import { goTo } from "@erp/shared/ui/goTo";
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
      setError(
        unansweredText(
          outcome.error,
          "Não foi possível confirmar a criação. Reenvie a mesma OS para consultar o resultado.",
        ),
      );
  }
  const { pending, busy } = command;
  return (
    <div className="order-new">
      <BackToOrders disabled={busy} />
      <h1 ref={goTo} tabIndex={-1}>
        Nova ordem de produção
      </h1>
      {error && (
        <p role="alert" className="field-refusal">
          {error}
        </p>
      )}
      {pending ? (
        <section className="order-stage" aria-label="Criação pendente">
          <h2>{pending.productName}</h2>
          <p>
            Ficha técnica V{pending.data.version} · {integerFormat.format(pending.data.quantity)}{" "}
            {pending.unit ?? lotUnit({ quantity: pending.data.quantity })}
          </p>
          <button
            className="order-action"
            type="button"
            disabled={busy}
            aria-busy={busy}
            onClick={() => void send(pending)}
          >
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

type Save = (data: CreateOrder, productName: string, unit?: string) => void;

function CreateForm({ start, save }: Readonly<{ start?: OrderStart; save: Save }>) {
  const catalog = useRead<PublishedProduct[]>(useApi(), productionPaths.products);
  if (catalog.value === "error") return <ProductionError retry={catalog.reload} part="as fichas publicadas" />;
  if (!catalog.value) return <StatusLine>Carregando fichas publicadas…</StatusLine>;
  if (!catalog.value.length)
    return (
      <p className="order-empty">
        Nenhuma ficha publicada nesta unidade. Publique uma ficha na Engenharia para criar uma OS.
      </p>
    );
  return <OrderForm published={catalog.value} start={start} save={save} />;
}
