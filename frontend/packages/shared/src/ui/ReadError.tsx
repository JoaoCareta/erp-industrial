import React from "react";

/** Falha de leitura com nova tentativa. Nenhum valor antigo ou zero aparece no lugar do dado ausente. */
export function ReadError({
  retry,
  message = "Não foi possível carregar os dados.",
}: Readonly<{
  retry: () => void;
  message?: string;
}>) {
  return (
    <div role="alert" className="order-error">
      <p>{message}</p>
      <button type="button" onClick={retry}>
        Tentar novamente
      </button>
    </div>
  );
}
