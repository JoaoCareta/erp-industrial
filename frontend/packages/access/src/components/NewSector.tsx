import React, { useId, useState } from "react";
import type { Administration } from "./useAdministration";
import { nameProblem } from "./EditorParts";

const SECTOR = "do setor";

/**
 * Cadastro do setor: a recusa da tela ou do servidor marca o campo até o nome mudar; enquanto o pedido dele não volta, o
 * botão diz "Cadastrando…" (terceiro dia, T1-17).
 */
export function NewSector({ admin }: Readonly<{ admin: Administration }>) {
  const [name, setName] = useState("");
  const [office, setOffice] = useState(false);
  const [tried, setTried] = useState(false);
  const [sending, setSending] = useState(false);
  const problem = nameProblem(name, SECTOR, tried);
  const problemId = useId();
  async function create(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    setTried(true);
    if (nameProblem(name, SECTOR)) return;
    setSending(true);
    const saved = await admin.submit({
      kind: "sectors",
      mode: "create",
      data: { name: name.trim(), productionStep: !office },
    });
    setSending(false);
    // A recusa mantém o nome para corrigir ou reenviar com a mesma chave.
    if (!saved) return;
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
      <button type="submit" className="ua-primary" disabled={admin.busy} aria-busy={sending || undefined}>
        {sending ? "Cadastrando…" : "Cadastrar setor"}
      </button>
      {problem && (
        <span id={problemId} className="ua-field-error" role="alert">
          {problem}
        </span>
      )}
    </form>
  );
}
