# Diario Markdown

Suite de diario personal en archivos **Markdown planos (`.md`)** organizados automáticamente por fecha, compuesta por una **app Android nativa en Java puro** y una **app web para Nextcloud** que comparten exactamente la misma estructura de carpetas y archivos.

## Estructura de carpetas y archivos

Cada entrada diaria se guarda como archivo Markdown estándar en la ruta:

```text
/[CarpetaBase]/[YYYY]/[mes_3_letras]/[DD].md
```

- Ejemplo (18 de noviembre de 2026): `/Diario/2026/nov/18.md`
- Meses en español de 3 letras en minúsculas: `ene`, `feb`, `mar`, `abr`, `may`, `jun`, `jul`, `ago`, `sep`, `oct`, `nov`, `dic`.
- Días con dos dígitos (`01.md` – `31.md`).
- Creación automática de las carpetas de año y mes al guardar.

---

## Contenido del repositorio

- [`android/`](android/) — Código fuente de **Diario Markdown para Android** (v1.3, `versionCode 4`, Java puro + Android SDK, sin Gradle ni dependencias externas).
- [`nextcloud/diario/`](nextcloud/diario/) — Código fuente de la **app Diario para Nextcloud** (v1.1.1, compatible con Nextcloud 31–35).
- [`dist/`](dist/) — Paquetes listos para instalar:
  - [`DiarioMarkdown-1.3.apk`](dist/DiarioMarkdown-1.3.apk) — APK firmado para Android (Android 8.0+ / API 26+).
  - [`diario-nextcloud-app-v5.zip`](dist/diario-nextcloud-app-v5.zip) — Paquete ZIP de la app de Nextcloud.

También disponibles en la sección [Releases](../../releases).

---

## App Android (`android/`)

### Características principales
- **Interfaz adaptable**: vertical en móvil (calendario arriba que se oculta automáticamente al escribir y botón **📅 Calendario** para recuperarlo) y horizontal/tablet (`layout-land`, calendario fijo a la izquierda y editor a la derecha).
- **Calendario interactivo**: cabecera azul con navegación de meses y botón *Hoy*, semana empezando en lunes (`L M X J V S D`), días con anotaciones resaltados en **verde** y día seleccionado en **azul**.
- **Barra de formato Markdown**: Negrita, Cursiva, Tachado, `H1`, `H2`, `H3`, Lista, Lista numerada, Tarea (`- [ ]`), Cita, Código y Enlace.
- **Guardado manual estricto**: nunca autoguarda; botones **Guardar** (verde) y **Descartar** (rojo) deshabilitados sin cambios y diálogo de confirmación ante cambios sin guardar al cambiar de día, mes, *Hoy* o pulsar *Atrás*.
- **Caché local + sincronización en segundo plano**:
  - Guarda los `.md` localmente al instante y los sube mediante una cola persistente en segundo plano.
  - Descarga el mes completo en segundo plano (hasta 4 descargas paralelas) para cambiar de día sin esperas y poder trabajar offline.
- **Almacenamiento remoto intercambiable**:
  - **WebDAV** (Nextcloud, OwnCloud o cualquier servidor WebDAV con `PROPFIND`, `MKCOL`, `GET`, `PUT` y Basic Auth).
  - **Google Drive API v3** (`drive.file`) con selector nativo de cuentas del dispositivo (`AccountManager`) y opciones avanzadas (OAuth 2.0 PKCE o Access Token).
- **Seguridad**: credenciales y tokens cifrados con AES-256-GCM en `AndroidKeyStore`.

### Compilación desde código fuente (sin Gradle)

Requiere OpenJDK 17 (`javac --release 8`), Android SDK Platform `android-36/android.jar`, `aapt2`, `d8`, `apksigner` y `python3`:

```bash
cd android
mkdir -p build/gen build/classes build/dex
aapt2 compile --dir res -o build/res.zip
aapt2 link -I "$ANDROID_SDK/android-36/android.jar" \
  --manifest AndroidManifest.xml \
  --min-sdk-version 26 --target-sdk-version 36 \
  --version-code 4 --version-name 1.3 \
  --java build/gen -o build/base.apk build/res.zip

javac --release 8 -classpath "$ANDROID_SDK/android-36/android.jar" -encoding UTF-8 \
  -d build/classes $(find java build/gen -name '*.java')

d8 --release --min-api 26 --lib "$ANDROID_SDK/android-36/android.jar" \
  --output build/dex $(find build/classes -name '*.class')
```

Empaqueta `build/dex/classes.dex` dentro de `build/base.apk` (con recursos alineados a 4 bytes) y firma con `apksigner`.

---

## App Nextcloud (`nextcloud/diario/`)

App web de Nextcloud (PHP + JS/CSS nativo, compatible con Nextcloud 31–35) que añade un icono **Diario** en la barra superior de Nextcloud para leer y editar las mismas entradas `/Diario/YYYY/mes/DD.md` desde el navegador de escritorio o móvil.

### Instalación en Nextcloud
1. Descarga `diario-nextcloud-app-v5.zip` (o copia la carpeta `nextcloud/diario/`).
2. Descomprime la carpeta `diario/` dentro del directorio `apps/` (o `custom_apps/`) de tu instalación de Nextcloud.
3. Ajusta propietario/permisos (p. ej. `www-data` o el usuario de Nextcloud) y actívala con:
   ```bash
   sudo -u www-data php occ app:enable diario
   ```

## Licencia

- App Android: **MIT License** (ver [`LICENSE`](LICENSE)).
- App Nextcloud: **AGPL-3.0** (ver [`nextcloud/diario/appinfo/info.xml`](nextcloud/diario/appinfo/info.xml)).
