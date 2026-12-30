import React, { useState } from "react";
import { DataTable } from "@erp/shared/ui/DataTable";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { useRead } from "@erp/shared/reads/useRead";
import { useRows } from "@erp/shared/reads/useRows";
import { useApi, usePermission } from "@erp/shared/session/PlantSession";
import { outdatedProductsPath, republishProduct, type OutdatedProduct } from "../api";
import type { Run } from "./useRun";

/**
 * Os produtos cuja última versão usa uma ficha diferente da atual desta peça (composição, 4.5). "Publicar nova versão" publica a mesma
 * ficha do produto, agora com a ficha publicada da peça; quem não publica fichas só vê a lista.
 */
export function OutdatedProducts({ part, run }: Readonly<{ part: string; run: Run }>) {
  const api = useApi();
  const canPublish = usePermission("engineering.publish");
  const read = useRead<OutdatedProduct[]>(api, outdatedProductsPath(part));
  // A confirmação da última republicação fica mesmo quando a lista se esvazia.
  const [done, setDone] = useState("");
  const { rows: products, problem } = useRows(read, "Não foi possível conferir os produtos desatualizados.");
  const republish = (product: OutdatedProduct) =>
    void run(async () => {
      const version = await republishProduct(api, product);
      setDone(product.name + " V" + version + " publicado.");
      read.refresh();
    });
  return (
    <>
      {problem}
      {products.length > 0 && (
        <section className="outdated-products" aria-labelledby="outdated-products-title">
          <h3 id="outdated-products-title">Produtos desatualizados</h3>
          <p>A nova versão de cada produto usa a ficha publicada desta peça; as versões já publicadas não mudam.</p>
          <DataTable
            label="Produtos desatualizados"
            columns={[
              "Produto",
              "Última versão",
              "Ficha da peça usada",
              ...(canPublish ? [{ label: "Ação", text: true } as const] : []),
            ]}
            rows={products.map((product) => ({
              id: product.productId,
              cells: [
                product.name,
                "V" + product.version,
                "V" + product.partVersion,
                ...(canPublish
                  ? [
                      <button key="publish" type="button" className="plain" onClick={() => republish(product)}>
                        Publicar nova versão
                      </button>,
                    ]
                  : []),
              ],
            }))}
          />
          <StatusLine>{done}</StatusLine>
        </section>
      )}
      {/* A última republicação esvazia a lista e tira o cartão: a confirmação passa para esta linha, que já estava aqui. */}
      <StatusLine>{products.length === 0 && done}</StatusLine>
    </>
  );
}
