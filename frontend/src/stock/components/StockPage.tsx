import React, { useState } from "react";
import { useRead } from "../../shared/reads/useRead";
import { useApi } from "../../shared/session/PlantSession";
import { ReadError } from "../../shared/ui/ReadError";
import { stockPaths } from "../api";
import { STOCK_READ_ERROR, type StockMaterial } from "../domain/movements";
import { MaterialStock } from "./MaterialStock";

export function StockPage({ materialId = "" }: { materialId?: string }) {
  const api = useApi();
  const materials = useRead<StockMaterial[]>(api, stockPaths.materials);
  const [selected, select] = useState(materialId);
  if (!materials.value) return <p role="status">Carregando materiais…</p>;
  if (materials.value === "error") return <ReadError retry={materials.reload} message={STOCK_READ_ERROR} />;
  if (!materials.value.length) return <p>Nenhum material disponível para esta unidade.</p>;
  const material = materials.value.find((item) => item.id === selected);
  return (
    <>
      <label>
        Material
        <select value={selected} onChange={(e) => select(e.target.value)}>
          <option value="">Escolha um material</option>
          {materials.value.map((item) => (
            <option key={item.id} value={item.id}>
              {item.code} · {item.name}
            </option>
          ))}
        </select>
      </label>
      {material && <MaterialStock key={material.id} material={material} />}
    </>
  );
}
