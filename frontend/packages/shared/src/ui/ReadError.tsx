import React from "react";

/**
 * Falha de leitura com nova tentativa. Nenhum valor antigo ou zero aparece no lugar do dado ausente. A leitura que o
 * servidor recusou com um motivo (o `refusal` do `useRead`) mostra só o motivo: repetir a mesma consulta não adianta.
 */
export function ReadError({
  retry,
  message = "Não foi possível carregar os dados.",
  refusal = null,
}: Readonly<{
  retry: () => void;
  message?: string;
  refusal?: string | null;
}>) {
  if (refusal !== null)
    return (
      <p role="alert" className="field-refusal">
        {refusal}
      </p>
    );
  return (
    <div role="alert" className="order-error">
      <p>{message}</p>
      <button type="button" onClick={retry}>
        Tentar novamente
      </button>
    </div>
  );
}
