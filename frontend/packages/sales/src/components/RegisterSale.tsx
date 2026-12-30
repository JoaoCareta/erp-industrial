import React from "react";
import type { PreparedSale } from "@erp/costs";
import { parseDecimal, parsePositiveDecimal } from "@erp/shared/domain/decimal";
import { todayIn } from "@erp/shared/format/dates";
import { money, moneyText } from "@erp/shared/format/money";
import { kits } from "@erp/shared/format/quantity";
import { useRead } from "@erp/shared/reads/useRead";
import { useRows } from "@erp/shared/reads/useRows";
import { useAllowed, useApi, useNavigate, useTimeZone } from "@erp/shared/session/PlantSession";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { formText } from "@erp/shared/ui/forms";
import { ReadError } from "@erp/shared/ui/ReadError";
import { registerSale, salesPaths, type ProductChannelTerms, type SalesChannel } from "../api";
import { atMost, available } from "../domain/refusals";
import { feeSummary, termsOf } from "../domain/terms";
import { ConfirmedEntry } from "./ConfirmedEntry";

type Option = { value: string; label: string };
type Values = Record<string, string>;
export type DraftProps = { initialDraft?: PreparedSale; onDraftConsumed?: () => void };
/**
 * [availability]: o disponível de acabados de cada produto, que limita a venda antes de enviar, e os kits em disputa por
 * recontagem, que a recusa cita.
 */
type Props = DraftProps & {
  products: Option[];
  availability: Map<string, { available: number; disputed: number }>;
  refresh: () => void;
};

/** O rascunho só preenche a venda quando produto e canal ainda estão disponíveis. */
function usableDraft(draft: PreparedSale | undefined, products: Option[], channels: SalesChannel[]) {
  return draft && products.some((p) => p.value === draft.productId) && channels.some((c) => c.id === draft.channelId)
    ? draft
    : undefined;
}

/** A referência negociada só vale para o mesmo produto e canal do rascunho. */
function referenceFor(draft: PreparedSale | undefined, values: Values) {
  if (!draft) return null;
  const same =
    (values.productId ?? draft.productId) === draft.productId &&
    (values.channel ?? draft.channelId) === draft.channelId;
  return same ? draft.referencePrice : null;
}

/** A venda de R$ 0,00 (preço zero; a quantidade começa em 1). No reenvio os campos ficam travados e não contam. */
function freeSale(form: HTMLFormElement) {
  const typed = formText(new FormData(form), "unitPrice");
  return parseDecimal(typed) !== null && parsePositiveDecimal(typed) === null;
}

const draftKeyOf = (draft?: PreparedSale) =>
  draft && JSON.stringify([draft.productId, draft.channelId, draft.unitPrice, draft.referencePrice]);

/** Sem canal habilitado não há venda nova: diz onde habilitar e leva até lá quem pode. */
function NoChannels() {
  const navigate = useNavigate();
  const canOpen = useAllowed("costs.unit", "costs.read");
  return (
    <div className="row">
      <p>Habilite um canal de venda em Custos e preços para registrar novas vendas.</p>
      {canOpen && (
        <button type="button" onClick={() => navigate({ page: "costs" })}>
          Abrir Custos e preços
        </button>
      )}
    </div>
  );
}

/**
 * Congela o canal e o preço de referência quando o operador confirma. Os reenvios repetem essa carga
 * mesmo depois de o canal ser alterado ou desabilitado.
 */
export function RegisterSale({ products, availability, initialDraft, onDraftConsumed, refresh }: Props) {
  const api = useApi();
  const timeZone = useTimeZone();
  const channels = useRead<SalesChannel[]>(api, salesPaths.channels);
  // Sem as condições (falha de leitura) a venda segue com o preço digitado, sem resumo de taxas e com o aviso.
  const read = useRead<ProductChannelTerms[]>(api, salesPaths.terms);
  const { rows: terms, problem } = useRows(read, "Não foi possível carregar as taxas dos canais de venda.");
  if (channels.value === "error")
    return <ReadError message="Não foi possível carregar os canais de venda." retry={channels.reload} />;
  if (!channels.value) return <p>Consultando canais de venda…</p>;
  const active = channels.value;
  const draft = usableDraft(initialDraft, products, active);
  const stockOf = (values: Record<string, string>) => availability.get(values.productId ?? draft?.productId ?? "");
  return (
    <>
      {!active.length && <NoChannels />}
      {problem}
      {/* Decisão do dono (R3CN02): a venda grátis é aceita, mas só depois de confirmada. */}
      <ConfirmedEntry
        when={freeSale}
        title="Registrar venda grátis?"
        effect="O total desta venda é R$ 0,00."
        confirm="Registrar venda grátis"
        cancel="Voltar"
      >
        <EntryForm
          command="sales.sale"
          label="Registrar venda"
          fields={[
            { name: "productId", label: "Produto", options: products, defaultValue: draft?.productId },
            { name: "date", label: "Data", kind: "date", defaultValue: todayIn(timeZone) },
            {
              name: "channel",
              label: "Canal",
              options: active.map((c) => ({ value: c.id, label: c.name })),
              defaultValue: draft?.channelId,
            },
            { name: "quantity", label: "Quantidade", kind: "integer", min: "1" },
            {
              name: "unitPrice",
              label: "Preço unitário (R$)",
              kind: "money",
              defaultValue: draft?.unitPrice,
              clearWhen: ["productId", "channel"],
              fill: (values) => moneyText(termsOf(terms, values.productId, values.channel)?.price ?? ""),
            },
          ]}
          shown={{
            after: "productId",
            label: "Disponível",
            value: (values) => {
              const stock = stockOf(values);
              return stock ? kits(stock.available) : "";
            },
          }}
          capture={(values) => {
            const channel = active.find((c) => c.id === values.channel);
            if (!channel) return null;
            // O servidor grava a referência do canal; a tela só a mostra.
            return { ...values, channel: channel.name, channelId: channel.id };
          }}
          preview={(values) => {
            const reference = referenceFor(draft, values);
            const fees = feeSummary(
              termsOf(terms, values.productId, values.channel),
              parseDecimal(values.unitPrice ?? ""),
            );
            return [reference == null ? null : "Preço de referência por unidade " + money(reference), fees]
              .filter(Boolean)
              .join(" · ");
          }}
          check={(values) => {
            const stock = stockOf(values);
            return atMost("quantity", stock?.available ?? 0, (n) => available(n, stock?.disputed))(values);
          }}
          submit={(id, v) => registerSale(api, id, v)}
          draftKey={draftKeyOf(initialDraft)}
          onDraftConfirmed={onDraftConsumed}
          done={refresh}
        />
      </ConfirmedEntry>
    </>
  );
}
