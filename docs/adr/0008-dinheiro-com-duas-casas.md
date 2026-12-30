# 0008: dinheiro com duas casas em todo o sistema

Data: 04/12/2026. Situação: aceita.

## Contexto

Em 03/12/2026 a fábrica decidiu que valor em reais tem só duas casas depois da vírgula. Até então o custo de compra por unidade saía na API com até 12 casas, o custo por unidade do intermediário com 6 e o simulador mostrava o preço por grama sem arredondar. Cinco domínios tinham a própria cópia do regex de valor em reais, cada uma com um número de dígitos, e o teto do preço dos canais (`MAX_CENTS`, cerca de R$ 10 trilhões) não era o do kernel (`Caps.UNIT_PRICE`, R$ 1 bilhão).

## Decisão

- Tudo que é digitado, gravado, enviado na API ou mostrado tem duas casas. Dinheiro digitado passa por `isMoneyText`/`moneyText` (`shared/kernel/Inputs.kt`), com teto `Caps.UNIT_PRICE` ou `Caps.DOCUMENT`; o valor é `Money`, que arredonda meio para cima.
- A conta intermediária usa precisão cheia e arredonda só o resultado: o preço por grama (`Limits.UNIT_COST_SCALE`) multiplicado pelas gramas e a soma ponderada da mão de obra (`DECIMAL128`) não aparecem em lugar nenhum antes do arredondamento final. Assim, R$ 0,004/g × 500 g dá R$ 2,00, e não R$ 0,00.
- Exceção de forma, não de regra: os canais de venda guardam e trafegam preço e taxa fixa em centavos (`Long`) e percentuais em pontos-base (`BasisPoints`). São inteiros exatos, com duas casas por construção; a conversão passa por `Money.ofCents`/`Money.cents`, e o teto é `Caps.UNIT_PRICE_CENTS`.

## Consequências

- O front não arredonda mais preço por unidade: mostra o que chega com `money`/`currency`.
- `BoundariesTest.moneyTextLivesInTheKernel` falha numa cópia do regex de reais fora do kernel; `KernelInputsTest` cobre centavos e tetos.
- Uma tela nova que mostre um custo unitário recebe o valor já em centavos e não precisa decidir arredondamento.

## Justificativa na documentação

As duas casas são regra do cliente. A documentação sustenta como o sistema a cumpre:

- [Java: BigDecimal](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/math/BigDecimal.html): decimal de precisão arbitrária, em que quem programa escolhe a escala e o arredondamento. Permite fazer a conta com precisão cheia e arredondar só o resultado.
- [Java: RoundingMode](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/math/RoundingMode.html): `HALF_UP` vai para o vizinho mais próximo e, no empate, para cima, que é o "meio para cima" do `Money`.
- [MariaDB: DECIMAL](https://mariadb.com/docs/server/reference/data-types/numeric-data-types/decimal): número exato de ponto fixo, com a quantidade de casas definida na coluna; `decimal(18,2)` guarda os centavos sem erro binário.
