import React from "react";
import type { Directory, Person } from "../domain/administration";

function AccessIcon({ denied }: Readonly<{ denied: boolean }>) {
  return (
    <svg aria-hidden="true" viewBox="0 0 20 20" fill="none" stroke="currentColor" strokeWidth="1.5">
      {denied ? (
        <>
          <rect x="3.5" y="8.5" width="13" height="9" rx="2" />
          <path d="M6.5 8.5v-3a3.5 3.5 0 0 1 7 0v3" />
        </>
      ) : (
        <>
          <circle cx="10" cy="10" r="7.5" />
          <path d="m6.5 10 2.5 2.5 4.5-5" />
        </>
      )}
    </svg>
  );
}

/**
 * O acesso por módulo: o servidor manda uma linha por conjunto de setores onde as ações valem, então a negação num setor
 * aparece como uma ação com menos setores (dia na fábrica, A1-14); as linhas do mesmo módulo ficam sob o nome dele.
 */
export function EffectiveAccess({ person, directory }: Readonly<{ person: Person; directory: Directory }>) {
  const effective = person.effective;
  if (!effective) return <p>Resumo de acesso indisponível.</p>;
  if (!effective.length) return <p>Nenhuma permissão concedida.</p>;
  return (
    <dl className="ua-effective">
      {[...new Set(effective.map((rule) => rule.moduleId))].map((moduleId) => (
        <div key={moduleId}>
          <dt>{directory.modules.find((module) => module.id === moduleId)?.name ?? moduleId}</dt>
          {effective
            .filter((rule) => rule.moduleId === moduleId)
            .map((rule) => (
              <dd key={rule.scope}>
                <AccessIcon denied={rule.access === "Sem acesso"} />
                <span>
                  {rule.access}
                  {rule.scope && <small>{rule.scope}</small>}
                </span>
              </dd>
            ))}
        </div>
      ))}
    </dl>
  );
}
