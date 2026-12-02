import React from "react";
import { useRead } from "../../shared/reads/useRead";
import { useApi } from "../../shared/session/PlantSession";
import { EntryForm } from "../../shared/ui/EntryForm";
import { ReadError } from "../../shared/ui/ReadError";
import { accessPaths, decideGrant, type GrantPage } from "../api";
import { actionLabel } from "../domain/actionLabels";

/** Concessão e revogação individual de ações operacionais, sempre com justificativa auditada. */
export function OperationalGrants() {
  const api = useApi();
  const grants = useRead<GrantPage>(api, accessPaths.grants);
  if (grants.value === "error") return <ReadError retry={grants.reload} />;
  if (!grants.value) return <p>Consultando permissões…</p>;
  const { accounts, actions } = grants.value;
  return (
    <>
      <ul>
        {accounts.map((a) => (
          <li key={a.id}>
            {a.name} · {a.actions.map(actionLabel).join(", ") || "Sem ações operacionais"}
          </li>
        ))}
      </ul>
      <EntryForm
        command="access.grant"
        label="Atualizar permissão"
        fields={[
          { name: "account", label: "Pessoa", options: accounts.map((a) => ({ label: a.name, value: a.id })) },
          { name: "action", label: "Ação", options: actions.map((k) => ({ label: actionLabel(k), value: k })) },
          {
            name: "decision",
            label: "Decisão",
            options: [
              { label: "Conceder", value: "allow" },
              { label: "Revogar", value: "deny" },
            ],
          },
          { name: "reason", label: "Justificativa", maxLength: 500 },
        ]}
        submit={(requestId, v) =>
          decideGrant(api, {
            account: String(v.account),
            action: String(v.action),
            requestId,
            enabled: v.decision === "allow",
            reason: String(v.reason),
          })
        }
        done={grants.refresh}
      />
    </>
  );
}
