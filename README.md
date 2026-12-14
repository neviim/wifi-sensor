# Sensor Wi-Fi

![Sensor Wi-Fi no modo paisagem monitorando o Escritório](docs/tela-paisagem.jpg)

O **Sensor Wi-Fi** é um app Android que transforma o celular num detector de movimento usando só a intensidade do sinal (RSSI) entre ele e o roteador.
Cada cômodo é calibrado com ele vazio, e o app guarda a assinatura de sinal desse ambiente.
Quando alguém se move ali, o sinal oscila e sai do padrão: os gráficos de pontos mostram isso em tempo real e o app registra o evento, identificando o cômodo calibrado mais compatível.
Tudo é gravado em CSV para análise e ajuste do algoritmo. A técnica detecta movimento, mas tem limites para perceber pessoas paradas.

## Interface

Design escuro e contido, com superfícies curvas, mostrador em relevo e tipografia leve. O orbe usa tons análogos com um contraste complementar:

- **Calmo:** ciano, índigo e violeta, com toques de turquesa.
- **Movimento:** âmbar, coral e magenta, com dourado.

Para dar volume, o orbe é desenhado em camadas: halo bicolor, espículas com gradiente giratório e pontas brilhantes, anel com bloom, núcleo com luz de borda e reflexo, e partículas em dois planos.

**Modo de monitoramento (paisagem):** com o celular de lado, o app entra em tela cheia imersiva, sem barras do sistema e com a tela sempre ligada. O layout é dedicado: orbe grande à esquerda e, à direita, só os dados monitorados (estado, cômodo e compatibilidade, RSSI, variação, desvio, gráfico de pontos, último evento e relógio). O bloco de texto se desloca alguns pixels a cada minuto para proteger a tela AMOLED contra marcas. A rotação segue o sensor mesmo com a rotação automática do sistema desligada.

**Modo limpo:** o botão de olho (ou um toque no orbe) mostra ou oculta os textos informativos sobre o orbe. A escolha fica salva.

| Aba | Conteúdo |
|---|---|
| **Monitor** | Orbe animado: o anel de espículas é o histórico real dos desvios de RSSI, cada mudança de sinal emite um pulso, e a cor e a amplitude seguem o índice de perturbação. Abaixo, o mostrador de desvio (% do limiar), o cômodo identificado com a compatibilidade, o gráfico de pontos dos últimos 60 s, a lista de cômodos e o último evento. |
| **Cômodos** | Cartões com a assinatura de cada cômodo (base, ruído, σ, data, aviso de calibração contaminada). Tocar num cartão define o cômodo monitorado (ou o modo automático). Tem recalibrar, renomear, excluir, calibrar novo e o progresso da calibração em andamento. |
| **Gráficos** | RSSI com a faixa de tolerância e o índice de perturbação com o limiar e os trechos de movimento. Janela de 1, 2 ou 5 min. |
| **Histórico** | Resumo do dia (eventos, último, duração total), lista de eventos com hora, duração e pico, exportação do CSV para Downloads e limpeza do histórico. |
| **Ajustes** | Sensibilidade; tempo de preparo (5/10/20 s) e duração (30/60/120 s) da calibração; vibração, tráfego auxiliar e tela ligada; aparência (textura de fundo Rocha, Malha ou Liso, com intensidade Sutil, Média ou Forte); botão para adicionar o atalho à tela inicial; diagnóstico da conexão. |

O log CSV grava uma linha por leitura em `/storage/emulated/0/Android/data/br.lab.wifisensor/files/wifi_AAAAMMDD.csv`.

### Textura de fundo

As imagens ficam em `app/src/main/res/drawable-nodpi/` (`bg_rock.jpg`, `bg_mesh.jpg`, 720 px de largura). Elas são recortadas para cobrir a tela, com um véu escuro e uma vinheta. As superfícies (seção do orbe, painel, cartões e navegação) são translúcidas para a textura aparecer por baixo. As imagens vieram das referências de design. Antes de distribuir o app, confirme a licença de uso delas.

### Desempenho

Medido no Galaxy J8 (Adreno 506) com `dumpsys gfxinfo`: cerca de 32 ms por quadro com a paleta em camadas e a textura de fundo, dentro do orçamento da taxa adaptativa de 20 fps em repouso e 25 fps com movimento.

- O fundo do orbe é pré-renderizado em bitmap.
- Não há alocações por quadro.
- As partes estáticas da tela usam camadas de hardware.
- A animação para quando o orbe não está visível.
- O gargalo medido eram as cerca de 480 linhas com anti-aliasing. A geometria foi reduzida para cerca de 300 segmentos.

## Como usar

1. Deixe o celular parado no local onde ele vai ficar, de preferência com as pessoas passando entre ele e o roteador.
2. Toque em **Calibrar cômodo**, informe o nome e saia do cômodo antes de a contagem de 10 s terminar. Fique fora até o fim da medição de 60 s.
3. Repita em cada cômodo onde o celular for usado.
4. Ajuste a sensibilidade se houver alarmes falsos ou se o app não detectar movimento.
5. Recalibre se mudar móveis, o roteador ou a posição do celular.

## Algoritmo

- **Calibração robusta:** descarta os 5 s iniciais. Calcula a base pela mediana e o σ pelo MAD (desvio absoluto mediano). O ruído é o percentil 75 do desvio em janelas de 5 s.
- **Índice:** `max(oscilação / (2·ruído), |média − base| / max(3σ, 2,5), |pico − base| / max(5σ, 4,5))`.
- **Base adaptativa:** acompanha derivas lentas do ambiente (constante de tempo de cerca de 30 s), só enquanto o sinal está estável.
- **Disparo:** 3 leituras seguidas acima do limiar. O evento termina após 3 s abaixo dele.
- **Reancoragem:** se o nível fica deslocado mas estável por cerca de 60 s, o evento é encerrado e a base passa a ser o novo nível. O RSSI não distingue uma pessoa parada de uma mudança no ambiente (porta, móvel), e sem essa regra o alarme não terminaria nunca.
- **Base persistente:** a base de cada cômodo (adaptada ou reancorada) é salva a cada 30 s, na reancoragem e ao fechar o app, e é restaurada na abertura. Recalibrar o cômodo descarta a base salva, e o cartão do cômodo mostra quando a base em uso foi reancorada.
- **Tráfego auxiliar:** pacotes UDP pequenos para o gateway (porta 9) mantêm o rádio ativo e aumentam a taxa de atualização do RSSI.

## Formato do CSV

```
timestamp;comodo;rssi_dbm;link_mbps;indice;movimento
```

`timestamp` em milissegundos (época Unix) e `movimento` = 1 durante um evento. Para copiar o arquivo para o computador:

```bash
adb pull /storage/emulated/0/Android/data/br.lab.wifisensor/files/
```

## Compilação e instalação

Requisitos: Android SDK (platform 35), Gradle 8.10+ e JDK 17+ (o do Android Studio serve). Na primeira compilação, o Gradle precisa de internet para baixar dependências.

```bash
export JAVA_HOME=~/android-studio/jbr
gradle assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

- Java puro, sem bibliotecas externas.
- `minSdk 26`, `targetSdk 34`. Um targetSdk menor é bloqueado pelo Google Play Protect.
- Permissões: Wi-Fi, localização (necessária para ler o BSSID), internet (tráfego auxiliar) e vibração.

### Home Assistant: radar de presença e sensores

O Wi-Fi sozinho não conta pessoas. Para isso, o app pode exibir os dados de um radar **LD2450** (ESPHome) e de um sensor de presença qualquer (PIR, mmWave) que estejam no Home Assistant. Ele lê a API REST a cada 1 s, só na rede local.

| Campo em Ajustes → Home Assistant | Exemplo | Uso |
|---|---|---|
| Endereço | `http://homeassistant.local:8123` | Endereço do HA na rede local |
| Token de acesso | (token de longa duração) | Criado no HA em **Perfil → Segurança → Tokens de acesso de longa duração** |
| Radar LD2450 (dispositivo) | `ld2450_escritorio` | O app usa `sensor.<disp>_presence_target_count` e `sensor.<disp>_target_{1..3}_{x,y}` (mm) |
| Sensor de presença | `binary_sensor.pir_motion_sensor_movimento` | Qualquer `binary_sensor` de presença ou movimento (opcional) |

O que muda com o radar ativo:
- **Orbe:** vira uma tela de radar vista de cima. O radar fica na base do anel, com o leque de cobertura de ±60° e alcance de 6 m, e cada pessoa aparece como um ponto dourado que se move suavemente.
- **Paisagem:** o estado principal passa a ser a contagem ("Ninguém", "1 pessoa", "2 pessoas"), em âmbar se o Wi-Fi também detectar movimento. A medida do meio vira a distância da pessoa mais próxima, e o estado do Wi-Fi vai para a linha do cômodo.
- **Retrato:** uma linha no painel do Monitor resume o radar e o sensor. Tocar nela abre os Ajustes.
- **Erros** aparecem em Ajustes, por exemplo "token recusado (401)", "entidade não encontrada" ou "sem conexão".

Configuração pelo computador, via ADB (o app aceita o comando mesmo aberto):

```bash
adb shell "am start -n br.lab.wifisensor/.MainActivity --es haUrl http://homeassistant.local:8123 \
  --es haToken SEU_TOKEN --es haRadar ld2450_escritorio --es haPresence binary_sensor.pir_motion_sensor_movimento"
```

Segurança: o token dá acesso ao Home Assistant. Ele fica salvo só no celular, nas preferências privadas do app, mas é enviado por HTTP sem criptografia na rede local. Por isso, use o app apenas na rede de casa, ou configure HTTPS no HA.

### Publicar no Home Assistant por MQTT

Com o broker configurado em **Ajustes → Publicar no Home Assistant · MQTT**, o celular aparece no HA como o dispositivo **Sensor Wi-Fi**, criado sozinho pela descoberta MQTT, na área sugerida **Escritório**:

| Entidade | Conteúdo |
|---|---|
| `binary_sensor.sensor_wifi_movimento` | Movimento detectado pelo Wi-Fi (publicado na hora em que muda) |
| `sensor.sensor_wifi_desvio` | Índice de perturbação, em % do limiar |
| `sensor.sensor_wifi_comodo` | Cômodo identificado |
| `sensor.sensor_wifi_rssi` | Sinal em dBm (diagnóstico) |

- **Envio:** o estado vai em JSON para `sensorwifi/<id>/state` a cada 5 s, ou na hora em que o movimento muda.
- **Disponibilidade:** usa `sensorwifi/<id>/availability`, com testamento (LWT), então o dispositivo fica "Indisponível" se o app parar.
- **Cliente:** MQTT 3.1.1 próprio (`MqttPublisher.java`), sem bibliotecas externas.

Configuração por ADB:

```bash
adb shell "am start -n br.lab.wifisensor/.MainActivity --es mqttHost homeassistant.local:1883 --es mqttUser USUARIO --es mqttPass SENHA"
```

Recomendado: um usuário do broker só para o celular, que possa ser revogado sem afetar o resto da casa.

### Atalho na tela inicial

O botão **Ajustes → Adicionar atalho à tela inicial** pede ao launcher um atalho fixado (`ShortcutManager.requestPinShortcut`). O sistema mostra a confirmação "Adicionar à Tela inicial?". O mesmo pedido pode ser disparado pelo computador:

```bash
adb shell am start -n br.lab.wifisensor/.MainActivity --ez pinShortcut true
```

Se o app já estiver aberto, feche-o antes (`adb shell am force-stop br.lab.wifisensor`): o parâmetro só é lido quando o app inicia.

### Renomear um cômodo

O botão **Renomear** no cartão do cômodo troca o nome sem recalibrar: a assinatura, a base salva, a seleção e o histórico de eventos passam para o novo nome. Pelo computador (funciona com o app aberto ou fechado):

```bash
adb shell "am start -n br.lab.wifisensor/.MainActivity --es renameRoom 'Nome antigo' --es renameTo 'Nome novo'"
```

## Limitações

- **Só RSSI:** o chip Wi-Fi Qualcomm não fornece CSI (Channel State Information) sem root e firmware modificado. A resolução é de 1 dB, com atualização a cada 1 a 2 s.
- **Pessoas paradas** quase não alteram o sinal e dificilmente são detectadas.
- **Identificar o cômodo** só funciona se cada cômodo tiver um nível de sinal bem diferente dos outros. Com um único roteador, cômodos à mesma distância dele se confundem.
- **Interferências** (eletrodomésticos, redes vizinhas, mudanças no roteador) exigem recalibração.

Para detectar presença com precisão, a alternativa é um ESP32 com firmware que extrai CSI, ou um sensor mmWave.

## Estrutura

```
app/src/main/java/br/lab/wifisensor/
├── MainActivity.java   # as cinco abas e a ligação com o motor
├── SensorEngine.java   # leitura do RSSI, calibração, detecção, eventos, CSV e ajustes
├── RoomStore.java      # persistência das calibrações por cômodo
├── OrbView.java        # orbe animado (Monitor)
├── DialView.java       # mostrador de desvio em relevo
├── DotChart.java       # gráfico de pontos compacto
├── GraphView.java      # gráficos de série temporal (aba Gráficos)
├── NavBar.java         # barra de navegação com botões circulares
├── EyeButton.java      # botão do modo limpo
├── TextureBackground.java # textura de fundo
├── HaClient.java       # leitura do Home Assistant (radar LD2450 e presença)
├── MqttPublisher.java  # publica o sensor no HA por MQTT (descoberta automática)
├── ArcPanel.java       # fundo de seção com borda curva
└── Ui.java             # paleta, tipografia e componentes
```

---
*Testado em um Samsung Galaxy J8 (SM-J810M) com Android 10. Data-base deste documento: 13/12/2026.*
