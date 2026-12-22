import React from "react";
import { StationHeader } from "./PlantWorkspace";

/** A entrada que não abriu (servidor fora do ar ou endereço sem empresa): o que houve e a nova tentativa. */
export function EntryStopped({ title, retry }: Readonly<{ title: string; retry: () => void }>) {
  return (
    <>
      <StationHeader controls={null} />
      <main className="workspace-content">
        <div role="alert" className="order-error">
          <h1>{title}</h1>
          <p>Confira o endereço e a rede e tente de novo. Se continuar, avise o administrador.</p>
          <button type="button" onClick={retry}>
            Tentar novamente
          </button>
        </div>
      </main>
    </>
  );
}
