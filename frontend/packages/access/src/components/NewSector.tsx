import React, { useId, useState } from "react";
import type { Administration } from "./useAdministration";

/** O limite do servidor para o nome do setor. */
const SECTOR_NAME_MAX = 128;

/** O que impede o nome: longo demais (avisado ao digitar, sem cortar) ou, depois de tentar cadastrar, vazio. */
function nameProblem(name: string, tried: boolean) {
  const length = name.trim().length;
  if (length > SECTOR_NAME_MAX) return `Use até ${SECTOR_NAME_MAX} caracteres no nome do setor (tem ${length}).`;
  return tried && !length ? "Informe o nome do setor." : "";
}

/** Cadastro do setor: a recusa da tela ou do servidor marca o campo até o nome mudar. */
export function NewSector({ admin }: Readonly<{ admin: Administration }>) {
  const [name, setName] = useState("");
  const [office, setOffice] = useState(false);
  const [tried, setTried] = useState(false);
  const problem = nameProblem(name, tried);
  const problemId = useId();
  async function create(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    setTried(true);
    if (nameProblem(name, true)) return;
    // A recusa mantém o nome para corrigir ou reenviar com a mesma chave.
    if (
      !(await admin.submit({ kind: "sectors", mode: "create", data: { name: name.trim(), productionStep: !office } }))
    )
      return;
    setName("");
    setOffice(false);
    setTried(false);
  }
  return (
    <form className="ua-new-sector" noValidate onSubmit={(e) => void create(e)}>
      <label>
        <span>Novo setor</span>
        {/* Revalidação R3AN03: travado durante o envio, como os outros comandos; o nome não muda até a resposta. */}
        <input
          value={name}
          disabled={admin.busy}
          aria-invalid={admin.refusedName === "sectors" || !!problem || undefined}
          aria-describedby={problem ? problemId : undefined}
          onChange={(e) => {
            setName(e.target.value);
            setTried(false);
            admin.edited("sectors");
          }}
        />
      </label>
      <label className="ua-sector-office">
        <input type="checkbox" checked={office} disabled={admin.busy} onChange={(e) => setOffice(e.target.checked)} />
        <span>Não é uma etapa da produção</span>
      </label>
      <button type="submit" className="ua-primary" disabled={admin.busy}>
        Cadastrar setor
      </button>
      {problem && (
        <span id={problemId} className="ua-field-error" role="alert">
          {problem}
        </span>
      )}
    </form>
  );
}
