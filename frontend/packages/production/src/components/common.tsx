import React from "react";
import { displayQuantity } from "@erp/shared/format/quantity";
import { useNavigate } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import type { MaterialUse } from "../domain/execution";
import "../production.css";

export function ProductionError({ retry, message }: Readonly<{ retry: () => void; message?: string }>) {
  return <ReadError retry={retry} message={message ?? "Não foi possível carregar os dados da produção."} />;
}

/** A OS que não abriu: o motivo da recusa do servidor (id inexistente), a falha com nova tentativa ou a consulta. */
export function Unopened({
  order,
  refusal,
  retry,
}: Readonly<{ order: "error" | null; refusal: string | null; retry: () => void }>) {
  if (refusal) return <p role="alert">{refusal}</p>;
  return order === "error" ? <ProductionError retry={retry} /> : <StatusLine>Carregando ordem…</StatusLine>;
}

export function BackToOrders({ disabled = false }: Readonly<{ disabled?: boolean }>) {
  const navigate = useNavigate();
  return (
    <button
      type="button"
      className="order-back"
      onClick={() => navigate({ page: "orders" })}
      disabled={disabled}
      aria-label="Voltar para ordens"
    >
      <span aria-hidden="true">‹</span> Ordens de produção
    </button>
  );
}

/** O fim do material na OS encerrada ([closedMaterial]): a perda do encerramento e o que voltou ao estoque. */
type ClosedTotals = { loss: string; returned: string };

function Closed({ closed, unitCode }: Readonly<{ closed: ClosedTotals; unitCode: string }>) {
  return (
    <>
      {/[1-9]/.test(closed.loss) && (
        <div>
          <dt>Perda no encerramento</dt>
          <dd>{displayQuantity(closed.loss, unitCode)}</dd>
        </div>
      )}
      <div>
        <dt>Devolvido ao estoque</dt>
        <dd>{displayQuantity(closed.returned, unitCode)}</dd>
      </div>
    </>
  );
}

/**
 * Reserva inicial, consumo apontado e reserva restante de um material da OS e, na OS liberada com falta, a falta que resta;
 * na OS encerrada ([closed]), a perda do encerramento e o devolvido no lugar da reserva restante. [unit] é a do "por"
 * ([perUnit]).
 */
export function MaterialTotals({
  material,
  perKit,
  unit = "unidade",
  closed,
  rounding,
}: Readonly<{ material: MaterialUse; perKit?: string; unit?: string; closed?: ClosedTotals; rounding?: string }>) {
  const { name, unitCode, initial, consumed, remaining, automatic = "0", adjusted = consumed, shortage } = material;
  return (
    <div className="order-material">
      <h3>{name}</h3>
      <dl>
        {perKit && (
          <div>
            <dt>{"Por " + unit}</dt>
            <dd>{displayQuantity(perKit, unitCode)}</dd>
          </div>
        )}
        {(consumed !== "0" || !perKit || closed) && (
          <>
            <div>
              <dt>Reserva inicial</dt>
              <dd>{displayQuantity(initial, unitCode)}</dd>
            </div>
            {automatic !== "0" && (
              <>
                <div>
                  <dt>Baixa automática</dt>
                  <dd>{displayQuantity(automatic, unitCode)}</dd>
                </div>
                <div>
                  <dt>Ajustes (sobra ou perda)</dt>
                  <dd>{displayQuantity(adjusted, unitCode)}</dd>
                </div>
              </>
            )}
            <div>
              <dt>Consumo apontado</dt>
              <dd>{displayQuantity(consumed, unitCode)}</dd>
            </div>
          </>
        )}
        {closed ? (
          <Closed closed={closed} unitCode={unitCode} />
        ) : (
          <div>
            <dt>Reserva restante</dt>
            <dd>{displayQuantity(remaining, unitCode)}</dd>
          </div>
        )}
        {shortage && (
          <div>
            <dt>Falta</dt>
            <dd>{displayQuantity(shortage, unitCode)}</dd>
          </div>
        )}
      </dl>
      {rounding && <p className="order-material-note">{rounding}</p>}
    </div>
  );
}
