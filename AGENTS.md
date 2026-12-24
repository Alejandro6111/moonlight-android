# AGENTS.md: reglas de este fork de Moonlight

Fork de Moonlight Android integrado con Centro Windows Total (CWT).

## Regla inquebrantable: no se toca el corazón de Moonlight

Bajo ningún concepto, sin excepciones, se modifica el código original de streaming:

- `app/src/main/jni/`
- `app/src/main/java/com/limelight/nvstream/`
- `app/src/main/java/com/limelight/binding/`
- `app/src/main/java/com/limelight/computers/`
- `app/src/main/java/com/limelight/utils/`
- El flujo principal de `app/src/main/java/com/limelight/Game.java`
- `PreferenceConfiguration.java` y `StreamSettings.java`, en `app/src/main/java/com/limelight/preferences/`

Si una función de CWT parece necesitar un cambio ahí, se busca otra forma o no se hace.

## Dónde vive lo de CWT

- **Código:** `app/src/main/java/com/limelight/cwt/`, con sus pruebas en `app/src/test/java/com/limelight/cwt/`.
- **Textos:** `cwt_strings.xml`, en `res/values/` (inglés) y `res/values-es/` (español).
- **Ajustes:** solo dentro de la categoría `cwt_category` de `res/xml/preferences.xml`. Se leen desde `CwtLinkStore`.
- **Interfaz original (por ejemplo, `AppView.java`):** solo ganchos mínimos que llamen a `com.limelight.cwt`.

El contrato `/v1` con el PC se define en el repositorio de Centro Windows Total, en `docs/contrato-android/`.

## Antes de entregar

1. `.\gradlew.bat testNonRootDebugUnitTest assembleNonRootDebug`, con todas las pruebas en verde.
2. `git status` y `git diff --stat`, para confirmar que no aparece ningún archivo del corazón de Moonlight.
