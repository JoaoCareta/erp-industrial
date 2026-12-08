import React from "react";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, usePermission } from "@erp/shared/session/PlantSession";
import { outdatedProductsPath, republishProduct, type OutdatedProduct } from "../api";
import type { Run } from "./useRun";

/**
 * Os produtos cuja última versão usa uma ficha anterior desta peça (composição, 4.5). "Publicar nova versão" publica a mesma
 * ficha do produto, agora com a ficha publicada da peça; quem não publica fichas só vê a lista.
 */
export function OutdatedProducts({ part, run }: Readonly<{ part: string; run: Run }>) {
  const api = useApi();
  const canPublish = usePermission("engineering.publish");
  const read = useRead<OutdatedProduct[]>(api, outdatedProductsPath(part));
  const products = read.value === "error" ? null : read.value;
  if (!products?.length) return null;
  const republish = (product: OutdatedProduct) =>
    void run(async () => {
      await republishProduct(api, product);
      read.refresh();
    });
  return (
    <section className="outdated-products" aria-labelledby="outdated-products-title">
      <h3 id="outdated-products-title">Produtos desatualizados</h3>
      <p>A nova versão de cada produto usa a ficha publicada desta peça; as versões já publicadas não mudam.</p>
      <ul>
        {products.map((product) => (
          <li key={product.productId}>
            <span>
              {product.name} · V{product.version} usa a ficha V{product.partVersion} desta peça
            </span>{" "}
            {canPublish && (
              <button type="button" onClick={() => republish(product)}>
                Publicar nova versão
              </button>
            )}
          </li>
        ))}
      </ul>
    </section>
  );
}
