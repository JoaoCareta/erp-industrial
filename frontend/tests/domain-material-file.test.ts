import { describe, expect, test } from "vitest";
import { compareFile, parseCsv, type Reference } from "../packages/engineering/src/domain/materialFile";

const ref = (id: string, code: string, name: string, active = true, unitId?: string): Reference => ({
  id,
  value: { code, name, active, unitId },
});

describe("leitura do CSV", () => {
  test("campos aparados, aspas escapadas e linha física de cada registro", () => {
    expect(parseCsv(' a , b \n"x ""y""",z')).toEqual([
      { line: 1, fields: ["a", "b"] },
      { line: 2, fields: ['x "y"', "z"] },
    ]);
  });

  test("descrição entre aspas com quebra de linha mantém a contagem", () => {
    expect(parseCsv('a,"b\nc"\nd,e\n\nf,g\n')).toEqual([
      { line: 1, fields: ["a", "b\nc"] },
      { line: 3, fields: ["d", "e"] },
      { line: 5, fields: ["f", "g"] },
    ]);
  });

  test("BOM inicial e finais de linha do Windows e do Mac antigo", () => {
    expect(parseCsv("﻿a,b\r\nc\rd﻿e")).toEqual([
      { line: 1, fields: ["a", "b"] },
      { line: 2, fields: ["c"] },
      { line: 3, fields: ["d﻿e"] },
    ]);
  });

  test("BOM fora do início faz parte do campo", () => {
    expect(parseCsv("a﻿b")).toEqual([{ line: 1, fields: ["a﻿b"] }]);
  });

  test("aspas incompletas ou fora do lugar", () => {
    expect(() => parseCsv('a,"bc')).toThrow(new Error("Campo entre aspas incompleto na linha 1"));
    expect(() => parseCsv('x\n"a\nb')).toThrow(new Error("Campo entre aspas incompleto na linha 2"));
    expect(() => parseCsv('a\nb"c')).toThrow(new Error("Aspas inválidas na linha 2"));
    expect(() => parseCsv('"a"b')).toThrow(new Error("Aspas inválidas na linha 1"));
  });
});

describe("conferência do arquivo", () => {
  const kg = ref("u1", "KG", "Quilo");
  const units = [kg, ref("u2", "L", "Litro"), ref("u3", "PC", "Peça", false)];
  const materials = [
    ref("m1", "MDF", "Chapa MDF", true, "u1"),
    ref("m2", "OLD", "Antigo", false, "u1"),
    ref("m3", "COLA", "Cola", true, "u2"),
    ref("m4", "TINTA", "Tinta", true, "u1"),
    ref("m5", "TINTA2", "Tinta", true, "u1"),
  ];
  const header = "código,descrição,unidade\n";
  const results = (body: string) => compareFile(header + body, materials, units).map((c) => c.result);

  test("resultado de cada linha", () => {
    const body = [
      "MDF,Chapa MDF,KG",
      "MDF2,Novo,KG",
      "OLD,Antigo,KG",
      "COLA,Cola,KG",
      "M,Nome,",
      "N,,KG",
      "X,Y,TON",
      "Z,Y,PC",
      ",Tinta,KG",
      ",Cola,KG",
      "COLA2,Outra,L",
    ].join("\n");
    expect(results(body)).toEqual([
      "Confere",
      "Material novo",
      "Material inativo",
      "Unidade divergente",
      "Informe a unidade",
      "Informe a descrição",
      "Unidade desconhecida",
      "Unidade inativa",
      "Descrição ambígua. Informe o código",
      "Informe o código",
      "Material novo",
    ]);
    expect(results("MDF,Chapa,KG")).toEqual(["Descrição divergente"]);
  });

  test("códigos repetidos apontam as linhas", () => {
    expect(compareFile(header + "A,a,KG\nB,b,KG\nA,c,KG", materials, units)).toEqual([
      { line: 2, fields: ["A", "a", "KG"], result: "Código repetido nas linhas 2, 4" },
      { line: 3, fields: ["B", "b", "KG"], result: "Material novo" },
      { line: 4, fields: ["A", "c", "KG"], result: "Código repetido nas linhas 2, 4" },
    ]);
  });

  test("o código compara como o servidor, sem caixa nem acento: o já cadastrado com outra grafia não é material novo", () => {
    expect(results("mdf,Chapa MDF,KG")).toEqual(["Código já cadastrado como MDF"]);
    expect(results("Cóla,Cola,l")).toEqual(["Código já cadastrado como COLA"]);
    expect(results("MDF,Chapa MDF,kg")).toEqual(["Confere"]);
    expect(results(["MDF,Chapa MDF,KG", "mdf,Chapa MDF,KG"].join("\n"))).toEqual([
      "Código repetido nas linhas 2, 3",
      "Código repetido nas linhas 2, 3",
    ]);
  });

  test("cabeçalho e colunas obrigatórios", () => {
    const message = new Error("Use o cabeçalho código,descrição,unidade");
    expect(() => compareFile("", materials, units)).toThrow(message);
    expect(() => compareFile("a,b,c\n", materials, units)).toThrow(message);
    expect(() => compareFile('"código,descrição",unidade\n', materials, units)).toThrow(message);
    expect(compareFile(header + "A,b\n", materials, units)).toEqual([
      { line: 2, fields: ["A", "b"], result: "Esperadas três colunas (código,descrição,unidade)" },
    ]);
    expect(compareFile(header, materials, units)).toEqual([]);
  });
});
