# Guía de Traffic Lights para Paper

Traffic Lights permite construir y coordinar semáforos en un servidor de Minecraft Java con Paper. Puedes montar señales en el mundo, vincularlas a una caja controladora y dejar que el plugin detecte los ejes de la carretera. También puedes programar turnos propios para situaciones como un giro protegido, un paso peatonal con pulsador o una entrada de emergencia.

La **caja controladora** ejecuta el ciclo y decide qué luces muestra cada señal. El **soporte** es el poste, brazo, pórtico o anclaje de pared. El **cabezal** es el conjunto de luces que se monta en el soporte. Un soporte puede tener varios cabezales, incluso de tipos distintos.

## Instalación

1. Elige el JAR que corresponda a la versión de tu servidor.
2. Pon ese JAR en la carpeta `plugins/` y arranca Paper.
3. Para usar los menús en español, establece `language: es_es` en `plugins/Traffic_Lights/config.yml` y reinicia.
4. Entra al mundo como operador o con el permiso `trafficlights.admin`. Los comandos de edición se ejecutan dentro del juego porque usan la posición y la mirada del jugador.

| Versión de Paper | Sufijo del JAR |
| --- | --- |
| 26.1.1 y 26.1.2 | `+mc.26.1.X.jar` |
| 26.2 | `+mc.26.2.jar` |
| 26.3 | `+mc.26.3.jar` |

Si compilas desde el repositorio, usa JDK 25 y ejecuta `./gradlew build` o `.\gradlew.bat build` en Windows. Los JAR quedan en `build/libs/`. [Instrucciones de compilación](../README.md#build-and-install)

## Colocar un soporte y montar un cabezal

1. Abre `/traffic design`. Puedes elegir **Coger este montaje** para empezar con una señal completa, o **Coger solo el soporte** si quieres montarla por piezas. El modelo ocupa temporalmente un hueco libre de la barra rápida.
2. Haz clic izquierdo para volver al catálogo y coger más modelos. **Coger un cabezal** abre una pantalla personalizada con las miniaturas en una cuadrícula 3×3. Pasa el cursor por una miniatura para ver la descripción y haz clic para cogerla. Cada pieza de la paleta se guarda en un hueco libre de la barra rápida. Cambia entre ellas con la rueda o con las teclas numéricas.
3. Apunta al suelo para colocar un soporte o a un hueco de un poste o brazo para montar un cabezal. La vista previa privada muestra dónde quedará. Gira con **F**, la tecla de intercambiar manos por defecto. **Mayús + F** cambia el brazo de lado en los montajes elevados o gira con más precisión en los demás modelos. Haz clic derecho para colocar la pieza tantas veces como quieras.
4. Pulsa **Q** con la pieza en la mano o sobre ella en el inventario para retirarla. Sustituye este atajo por tu tecla de tirar si la has cambiado. Al retirar la última pieza se cierra la paleta. Usa `/traffic design clear` para vaciarla de una vez.

Con el paquete de recursos cargado, los controles aparecen en un panel abajo a la derecha mientras sostienes una pieza.

Para quitar un cabezal concreto, elige **Herramienta para quitar cabezales** en el catálogo o usa `/traffic design remove`. Apunta al cabezal y comprueba la vista previa antes de retirarlo con clic derecho. La herramienta conserva el soporte, sus otros cabezales y el vínculo con la caja.

El catálogo incluye postes de acera, montajes de esquina, pasos peatonales, brazos elevados, pórticos y soportes de pared. `/traffic design wall` abre directamente el montaje de pared. Apunta a la cara vertical en la que quieras fijarlo.

Cada soporte admite hasta 16 cabezales. Los tipos disponibles incluyen semáforos de vehículos y de dos luces, flechas a izquierda, derecha y recto, señales para peatones con o sin cuenta atrás, señales para bicis y transporte público y balizas de aviso. [Vistas de los soportes y galería de cabezales](README.md)

### Ajustar un montaje ya colocado

Apunta a la base y ejecuta `/traffic edit`. En **Vista previa en el mundo**, agáchate y haz clic derecho sobre un cabezal para agarrarlo. Apunta para moverlo. La rueda ajusta el valor indicado en pantalla y **F** alterna entre giro, inclinación, alabeo y distancia. Agáchate para un ajuste más fino.

Haz clic izquierdo para dejar el cabezal en el borrador, o agáchate y haz clic izquierdo para cancelar el movimiento. Vuelve a la edición con `/traffic resume` y pulsa **Guardar semáforo** para aplicar el borrador. **Soporte y medidas** permite cambiar la altura, longitud y orientación del montaje. Al cambiar de soporte, el editor recoloca los cabezales sobre la nueva estructura.

Los postes y las patas de los pórticos tienen colisión invisible de un bloque de ancho. Puedes montar y ajustar cabezales con el diseñador y pulsar los botones peatonales. Cada tramo horizontal del brazo queda libre.

## Crear y vincular un controlador

1. Coloca una caja desde el catálogo o apunta a un bloque y usa `/traffic box [nombre]`.
2. Abre la caja con clic derecho. En **Conectar semáforo**, selecciona el montaje por su orientación y coordenadas, y confirma con **Vincular a la caja**.
3. Repite con todos los montajes que deban compartir ciclo, incluidos los peatonales. La caja y sus señales deben estar en el mismo mundo.
4. Abre **Ciclo de fases** para ver la fase activa y sus tiempos. En **Coordinación del cruce** puedes revisar los ejes y el funcionamiento de los pasos peatonales.

También puedes apuntar a una caja y ejecutar `/traffic select`, luego apuntar a la base de una señal y ejecutar `/traffic link`. Si retiras una caja, sus señales quedan desvinculadas y apagadas hasta que se vuelvan a vincular.

## Coordinación automática

Las cajas nuevas detectan los ejes a partir de la orientación de un cabezal de vehículos vinculado. El cálculo combina el giro de la colocación, el soporte y el cabezal. Los semáforos del mismo eje comparten turno aunque miren en sentidos opuestos. Los del eje perpendicular se alternan. Con la misma regla se pueden montar cruces diagonales.

Cada cabezal de vehículos debe quedar a un máximo de 35° de uno de los ejes, en cualquiera de sus dos sentidos. Si queda entre ambos, permanece en rojo. El ciclo genera turnos para los ejes que tienen cabezales asignados. Con dos ejes activos, el ciclo habitual da 20 segundos de verde a cada vía, seguidos de 3 segundos de ámbar y 1 segundo de todo en rojo. Si solo hay un eje y carece de pasos peatonales, mantiene el verde.

### Pasos peatonales

En un cruce de dos ejes, el cabezal peatonal debe mirar a través de la cebra hacia la otra acera. La caja usa esa orientación para identificar la vía que corta el paso. Por defecto, después de que esa vía pase a rojo y transcurra un segundo de seguridad, el paso recibe 7 segundos de verde y 6 de despeje intermitente. Todos los vehículos permanecen en rojo durante el paso y el despeje. Antes de reanudar el tráfico hay un segundo adicional de todo en rojo. Los cabezales con cuenta atrás muestran el tiempo que queda hasta terminar el despeje.

Para que el paso espere a alguien, abre **Coordinación del cruce → Requerir pulsador**. Cualquier jugador puede hacer clic derecho en uno de los postes peatonales para pedir el siguiente turno del paso. Un operador también puede hacerlo desde **Solicitudes de paso**. Usa **Activar paso automático** para volver al ciclo sin petición.

### Ejemplos de montaje

| Escenario | Cómo organizarlo |
| --- | --- |
| Cruce de cuatro brazos | Vincula las cuatro entradas a la misma caja. Los dos sentidos de cada vía comparten eje. Vincula también las parejas peatonales de cada cebra. |
| Unión en T | Vincula las tres entradas. Los dos sentidos de la vía principal comparten turno y el ramal perpendicular tiene el suyo. |
| Paso de cebra en una recta | Vincula ambos sentidos de la vía y los cabezales de las dos aceras. El turno peatonal detiene toda la vía. |
| Flecha de giro protegido | Usa un programa manual. Asigna un grupo independiente a la flecha, déjale una fase propia y marca los grupos incompatibles como conflictos. |

## Programas manuales y modos de funcionamiento

Para controlar turnos por carril o darle una fase propia a una flecha, elige **Coordinación del cruce → Usar programa manual**. Abre el editor de cada cabezal y asígnale un grupo. Los cabezales de un mismo grupo reciben el mismo estado. La primera vez que una caja nueva pasa a manual, sus cabezales de vehículos con grupos predeterminados toman la asignación de ejes detectada. En cajas que ya tenían un programa manual, se recuperan sus grupos y fases guardados.

En **Ciclo de fases** se editan la duración y los estados de cada grupo. El programa admite hasta 64 fases, de 0,1 a 600 segundos cada una. Los grupos que quedan fuera de una fase reciben rojo si el tipo de cabezal tiene luz roja. **Orden y activación** permite mover fases y exigir una petición para ejecutarlas. La primera fase debe ejecutarse siempre. Para completar un paso bajo demanda, pon el verde, el despeje y el todo en rojo en fases consecutivas con la misma petición. En **Conflictos**, registra los pares de grupos incompatibles para que el editor rechace fases que les den paso simultáneamente.

| Modo | Comportamiento |
| --- | --- |
| Automático | Ejecuta el ciclo de fases de la caja, con coordinación por orientación o con el programa manual elegido. |
| Mantenimiento | Aplica la señal de mantenimiento elegida en **Ajustes de emergencia**. |
| Fallo | Aplica la señal de fallo configurada. Puedes activar una entrada de redstone para simularlo. |
| Todo en rojo | Envía el estado de rojo a todas las señales conectadas. |
| Apagado | Apaga las luces de las señales conectadas. |

Mantenimiento y fallo pueden usar rojo, rojo intermitente, ámbar intermitente o luces apagadas. Si activas **Usar redstone como entrada de fallo**, alimenta el bloque bajo la caja o el bloque situado justo encima de ese soporte. Al quitar la corriente, una caja configurada para ejecutar el ciclo vuelve a él después de un breve todo en rojo.

## Configuración y paquete de recursos

El archivo de configuración está en `plugins/Traffic_Lights/config.yml`. Este ejemplo deja los valores de distribución local y cambia el idioma a español.

```yaml
language: es_es

collision:
  poles: true

rendering:
  lod:
    enabled: true
    compact-distance: 20
    distant-enabled: false
    distant-distance: 48

resource-pack:
  enabled: true
  public-address: 'localhost'
  bind-address: '0.0.0.0'
  port: 8254
  public-port: 0
  required: true
  use-nexo: true
```

- **Colisión.** Cambia `collision.poles` a `false` y reinicia para desactivarla. Las barreras antiguas que había creado el plugin se retiran a medida que se cargan los chunks. Las barreras colocadas a mano se conservan.
- **Detalle a distancia.** `rendering.lod.compact-distance` fija en bloques dónde empieza la versión 3D ligera. Aumenta esta distancia para conservar el detalle original desde más lejos. Puedes habilitar un segundo nivel con `distant-enabled` y ajustar su comienzo con `distant-distance`. Usa `rendering.lod.enabled: false` para conservar los modelos originales a cualquier distancia. Reinicia después del cambio.
- **Paquete de recursos.** Añade los modelos 3D de los soportes y cabezales, las luces, la caja y los iconos del editor. Con `required: true`, Traffic Lights exige aceptar el paquete cuando se encarga de enviarlo. En una instalación con entrega opcional, el plugin usa materiales nativos de Minecraft para mantener visibles las señales si el jugador no carga el paquete.
- **Acceso remoto.** Sustituye `localhost` por la IP o el nombre alcanzable por los jugadores y permite el acceso TCP al puerto de descarga. Usa `public-port` si el puerto accesible desde fuera es distinto del puerto local `port`. El valor `0` anuncia el mismo puerto.
- **Nexo.** Si está instalado y `use-nexo` está activo, Traffic Lights registra su paquete para que Nexo lo combine y lo distribuya según su configuración. [Configuración de Nexo en el repositorio](../README.md#automatic-resource-pack)

Las colocaciones, vínculos y programas se guardan en `plugins/Traffic_Lights/traffic.json`. Incluye ese archivo, la configuración y el mundo en las copias de seguridad.

### Actualizaciones y traducciones personalizadas

Al arrancar, el plugin crea `plugins/Traffic_Lights/lang/en_us.yml` y `plugins/Traffic_Lights/lang/es_es.yml`. Edita esos archivos para cambiar los textos del servidor. El idioma se selecciona en `config.yml` para todos los jugadores. También puedes añadir un catálogo propio en `lang/` y elegirlo en la misma opción. Las claves que falten recurren al catálogo inglés.

Al actualizar, el plugin añade las claves nuevas a la configuración y a las traducciones. En la primera migración conserva todos los valores que ya existan. En actualizaciones posteriores, cambia los valores que aún coincidan con el original anterior y conserva las ediciones y claves añadidas por administradores. Guarda la carpeta `.bundled-defaults/` junto a los archivos del plugin cuando hagas una copia de seguridad. Contiene la referencia que permite distinguir una versión anterior de una personalización.

## Referencia de comandos

Los argumentos entre corchetes son opcionales. Los comandos requieren `trafficlights.admin`, asignado a operadores por defecto.

| Comando | Acción |
| --- | --- |
| `/traffic design [wall\|clear\|remove]` | Abre la paleta, toma el montaje de pared, vacía la paleta o coge la herramienta para quitar cabezales. |
| `/traffic resume` | Vuelve al diseño o borrador actual. |
| `/traffic inspect` | Abre la edición de un cabezal al que apuntas en la vista previa. |
| `/traffic box [nombre]` | Coloca una caja controladora en el punto al que apuntas. |
| `/traffic signal [soporte] [cabezal] [nombre]` | Coloca un semáforo directamente. El autocompletado muestra los tipos. |
| `/traffic edit` | Abre el editor de la caja o del semáforo al que apuntas. |
| `/traffic select` | Selecciona la caja a la que apuntas para vincular señales. |
| `/traffic link` y `/traffic unlink` | Vinculan la señal a la caja seleccionada o la desvinculan. |
| `/traffic mode <modo>` | Cambia el modo de la caja apuntada. Valores disponibles `AUTO`, `MAINTENANCE`, `FAULT`, `OFF` y `ALL_RED`. |
| `/traffic id` | Muestra el identificador de la colocación y permite copiarlo. |
| `/traffic remove` | Retira la colocación a la que apuntas. |

## Problemas habituales

| Qué ves | Qué revisar |
| --- | --- |
| El cabezal se queda apagado | Comprueba el vínculo y el modo de la caja. Las balizas quedan apagadas en coordinación automática y se pueden programar en manual. |
| Una vía siempre se queda en rojo | Revisa los ejes detectados y el giro del soporte y del cabezal en **Coordinación del cruce**. En manual, comprueba que el grupo tenga una fase que le dé paso. |
| El paso peatonal sigue en rojo | Comprueba que sus cabezales estén vinculados a la misma caja que la vía. Si está activo **Requerir pulsador**, solicita paso con clic derecho. |
| El catálogo indica que la barra está llena | Deja libre un hueco en la barra rápida y vuelve a coger el modelo. |
| Un jugador remoto carece de los modelos | Comprueba que pueda alcanzar el nombre y puerto públicos del paquete, o que Nexo esté enviando el paquete combinado. |
| Un cabezal antiguo quedó separado del poste después de cambiar el soporte | Abre **Soporte y medidas**, pulsa **Aplicar** y guarda el montaje para reajustarlo. |
