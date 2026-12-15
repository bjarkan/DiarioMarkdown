<div id="diario-root" class="diario-container">
    <aside class="diario-sidebar">
        <div class="diario-cal-header">
            <button type="button" id="cal-prev-month" class="diario-nav-btn" title="Mes anterior">&lt;</button>
            <span id="cal-month-label" class="diario-month-title">Cargando...</span>
            <button type="button" id="cal-next-month" class="diario-nav-btn" title="Mes siguiente">&gt;</button>
        </div>

        <div class="diario-cal-weekdays">
            <span>L</span><span>M</span><span>X</span><span>J</span><span>V</span><span>S</span><span>D</span>
        </div>

        <div id="cal-days-grid" class="diario-cal-grid"></div>

        <div class="diario-cal-footer">
            <button type="button" id="cal-today-btn" class="diario-today-btn">Ir a hoy</button>
            <div class="diario-legend">
                <span class="legend-dot"></span> Día con anotaciones
            </div>
        </div>
    </aside>

    <section class="diario-editor-pane">
        <div class="diario-topbar">
            <div class="diario-date-info">
                <h2 id="editor-date-title">Cargando...</h2>
                <span id="editor-file-path" class="diario-path-badge"></span>
                <span id="editor-unsaved-badge" class="diario-unsaved-badge hidden">Sin guardar</span>
            </div>

            <div class="diario-toolbar" role="toolbar" aria-label="Formato Markdown">
                <button type="button" data-md="bold" title="Negrita (Ctrl+B)"><b>B</b></button>
                <button type="button" data-md="italic" title="Cursiva (Ctrl+I)"><i>I</i></button>
                <button type="button" data-md="strike" title="Tachado"><s>S</s></button>
                <span class="toolbar-sep"></span>
                <button type="button" data-md="h1" title="Título 1">H1</button>
                <button type="button" data-md="h2" title="Título 2">H2</button>
                <button type="button" data-md="h3" title="Título 3">H3</button>
                <span class="toolbar-sep"></span>
                <button type="button" data-md="ul" title="Lista con viñetas">• Lista</button>
                <button type="button" data-md="ol" title="Lista numerada">1. Lista</button>
                <button type="button" data-md="check" title="Lista de tareas">☑ Tarea</button>
                <span class="toolbar-sep"></span>
                <button type="button" data-md="quote" title="Cita">❝ Cita</button>
                <button type="button" data-md="code" title="Código">&lt;/&gt;</button>
                <button type="button" data-md="link" title="Enlace">🔗</button>
            </div>
        </div>

        <div class="diario-textarea-wrapper">
            <textarea id="diario-textarea" placeholder="Escribe aquí tus anotaciones en Markdown para este día..."></textarea>
        </div>

        <div class="diario-bottom-bar">
            <span id="editor-status-msg" class="diario-status-msg"></span>
            <div class="diario-actions">
                <button type="button" id="btn-discard" class="diario-btn-discard" disabled>Descartar</button>
                <button type="button" id="btn-save" class="diario-btn-save" disabled>Guardar</button>
            </div>
        </div>
    </section>
</div>
