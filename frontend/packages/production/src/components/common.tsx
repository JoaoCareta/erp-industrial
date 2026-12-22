import React from "react";
import { useNavigate } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import "../production.css";

/** Falha de leitura; [part] diz qual parte da tela não veio: "as ordens", "o consumo da OS". */
export function ProductionError({ retry, part }: Readonly<{ retry: () => void; part: string }>) {
  return <ReadError retry={retry} message={"Não foi possível carregar " + part + "."} />;
}

/** A OS que não abriu: o motivo da recusa do servidor (id inexistente), a falha com nova tentativa ou a consulta. */
export function Unopened({
  order,
  refusal,
  retry,
}: Readonly<{ order: "error" | null; refusal: string | null; retry: () => void }>) {
  if (refusal) return <ReadError retry={retry} refusal={refusal} />;
  return order === "error" ? (
    <ProductionError retry={retry} part="a ordem de produção" />
  ) : (
    <StatusLine>Carregando ordem…</StatusLine>
  );
}

export function BackToOrders({ disabled = false }: Readonly<{ disabled?: boolean }>) {
  const navigate = useNavigate();
  return (
    <button type="button" className="order-back" onClick={() => navigate({ page: "orders" })} disabled={disabled}>
      <span aria-hidden="true">‹</span> Voltar para ordens
    </button>
  );
}

/** O motivo da recusa, logo abaixo do campo; [id] é o `aria-describedby` dele. */
export function FieldError({ id, text }: Readonly<{ id: string; text: string | undefined }>) {
  if (!text) return null;
  return (
    <p id={id} role="alert" className="field-error">
      {text}
    </p>
  );
}

/** Os atributos do campo recusado: a marca e a ligação com o motivo ([FieldError]). */
export const refusedField = (id: string, text: string | undefined) =>
  text ? { "aria-invalid": true, "aria-describedby": id } : {};
