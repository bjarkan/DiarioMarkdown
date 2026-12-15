(function() {
    function getRequestToken() {
        if (typeof OC !== 'undefined' && OC.requestToken) {
            return OC.requestToken;
        }
        const meta = document.querySelector('meta[name="requesttoken"]');
        if (meta) return meta.getAttribute('content');
        return document.body.getAttribute('data-requesttoken') || '';
    }

    function getAppUrl(path) {
        if (typeof OC !== 'undefined' && typeof OC.generateUrl === 'function') {
            return OC.generateUrl(path);
        }
        const webroot = document.body.getAttribute('data-webroot') || '';
        return webroot + '/index.php' + path;
    }

    function initDiario() {
        const root = document.getElementById('diario-root');
        if (!root || root.dataset.initialized) return;
        root.dataset.initialized = 'true';

        const MONTH_LABELS = [
            'Enero', 'Febrero', 'Marzo', 'Abril', 'Mayo', 'Junio',
            'Julio', 'Agosto', 'Septiembre', 'Octubre', 'Noviembre', 'Diciembre'
        ];

        const today = new Date();
        let viewYear = today.getFullYear();
        let viewMonth = today.getMonth();

        let selectedDate = {
            year: today.getFullYear(),
            month: today.getMonth() + 1,
            day: today.getDate()
        };

        let savedContent = '';
        let isDirty = false;
        let daysWithEntries = new Set();

        const calMonthLabel = document.getElementById('cal-month-label');
        const calDaysGrid = document.getElementById('cal-days-grid');
        const textarea = document.getElementById('diario-textarea');
        const btnSave = document.getElementById('btn-save');
        const btnDiscard = document.getElementById('btn-discard');
        const dateTitle = document.getElementById('editor-date-title');
        const filePathBadge = document.getElementById('editor-file-path');
        const unsavedBadge = document.getElementById('editor-unsaved-badge');
        const statusMsg = document.getElementById('editor-status-msg');

        function pad2(n) {
            return String(n).padStart(2, '0');
        }

        function setDirty(dirty) {
            isDirty = dirty;
            btnSave.disabled = !dirty;
            btnDiscard.disabled = !dirty;
            if (dirty) {
                unsavedBadge.classList.remove('hidden');
            } else {
                unsavedBadge.classList.add('hidden');
            }
        }

        window.addEventListener('beforeunload', (e) => {
            if (isDirty) {
                e.preventDefault();
                e.returnValue = '';
            }
        });

        textarea.addEventListener('input', () => {
            setDirty(textarea.value !== savedContent);
        });

        async function loadMonthHighlights() {
            const url = getAppUrl(`/apps/diario/api/month?year=${viewYear}&month=${pad2(viewMonth + 1)}`);
            try {
                const resp = await fetch(url, {
                    headers: { 'requesttoken': getRequestToken() }
                });
                const data = await resp.json();
                daysWithEntries = new Set(data.days || []);
            } catch (err) {
                console.error('Error cargando días del mes:', err);
                daysWithEntries = new Set();
            }
            renderCalendar();
        }

        function renderCalendar() {
            calMonthLabel.textContent = `${MONTH_LABELS[viewMonth]} ${viewYear}`;
            calDaysGrid.innerHTML = '';

            const firstDay = new Date(viewYear, viewMonth, 1).getDay();
            const startOffset = (firstDay === 0) ? 6 : firstDay - 1;
            const daysInMonth = new Date(viewYear, viewMonth + 1, 0).getDate();

            for (let i = 0; i < startOffset; i++) {
                const emptyCell = document.createElement('div');
                emptyCell.className = 'diario-day empty';
                calDaysGrid.appendChild(emptyCell);
            }

            for (let day = 1; day <= daysInMonth; day++) {
                const btn = document.createElement('button');
                btn.type = 'button';
                btn.className = 'diario-day';
                btn.textContent = day;

                const dayPadded = pad2(day);
                if (daysWithEntries.has(dayPadded)) {
                    btn.classList.add('has-entry');
                }

                if (
                    day === today.getDate() &&
                    viewMonth === today.getMonth() &&
                    viewYear === today.getFullYear()
                ) {
                    btn.classList.add('today');
                }

                if (
                    day === selectedDate.day &&
                    (viewMonth + 1) === selectedDate.month &&
                    viewYear === selectedDate.year
                ) {
                    btn.classList.add('selected');
                }

                btn.addEventListener('click', () => {
                    if (
                        day === selectedDate.day &&
                        (viewMonth + 1) === selectedDate.month &&
                        viewYear === selectedDate.year
                    ) {
                        return;
                    }

                    if (isDirty) {
                        const confirmLeave = window.confirm(
                            'Tienes cambios sin guardar en este día. Si cambias de fecha se perderán.\n\n¿Deseas continuar y descartar los cambios?'
                        );
                        if (!confirmLeave) {
                            return;
                        }
                    }

                    selectDate(viewYear, viewMonth + 1, day);
                });

                calDaysGrid.appendChild(btn);
            }
        }

        async function selectDate(year, month, day) {
            selectedDate = { year, month, day };
            renderCalendar();

            dateTitle.textContent = `${day} de ${MONTH_LABELS[month - 1]} de ${year}`;
            statusMsg.textContent = 'Cargando nota...';
            textarea.disabled = true;

            const url = getAppUrl(`/apps/diario/api/entry?year=${year}&month=${pad2(month)}&day=${pad2(day)}`);
            try {
                const resp = await fetch(url, {
                    headers: { 'requesttoken': getRequestToken() }
                });
                const data = await resp.json();
                savedContent = data.content || '';
                textarea.value = savedContent;
                filePathBadge.textContent = data.path || '';
                setDirty(false);
                statusMsg.textContent = data.exists ? 'Nota cargada' : 'Día sin anotaciones previas';
            } catch (err) {
                statusMsg.textContent = 'Error al cargar la nota';
                console.error(err);
            } finally {
                textarea.disabled = false;
            }
        }

        btnSave.addEventListener('click', async () => {
            btnSave.disabled = true;
            btnDiscard.disabled = true;
            statusMsg.textContent = 'Guardando...';

            const url = getAppUrl('/apps/diario/api/entry');
            const payload = {
                year: String(selectedDate.year),
                month: pad2(selectedDate.month),
                day: pad2(selectedDate.day),
                content: textarea.value
            };

            try {
                const resp = await fetch(url, {
                    method: 'POST',
                    headers: {
                        'Content-Type': 'application/json',
                        'requesttoken': getRequestToken()
                    },
                    body: JSON.stringify(payload)
                });
                const data = await resp.json();
                if (data.status === 'ok') {
                    savedContent = textarea.value;
                    setDirty(false);
                    statusMsg.textContent = `Guardado correctamente (${new Date().toLocaleTimeString()})`;

                    const dayPadded = pad2(selectedDate.day);
                    if (savedContent.trim().length > 0) {
                        daysWithEntries.add(dayPadded);
                    } else {
                        daysWithEntries.delete(dayPadded);
                    }
                    renderCalendar();
                } else {
                    statusMsg.textContent = 'Error al guardar: ' + (data.error || 'Desconocido');
                    setDirty(true);
                }
            } catch (err) {
                statusMsg.textContent = 'Error de conexión al guardar';
                setDirty(true);
            }
        });

        btnDiscard.addEventListener('click', () => {
            if (!isDirty) return;
            const ok = window.confirm('¿Descartar los cambios no guardados y restaurar el contenido original?');
            if (ok) {
                textarea.value = savedContent;
                setDirty(false);
                statusMsg.textContent = 'Cambios descartados';
            }
        });

        document.getElementById('cal-prev-month').addEventListener('click', () => {
            viewMonth--;
            if (viewMonth < 0) {
                viewMonth = 11;
                viewYear--;
            }
            loadMonthHighlights();
        });

        document.getElementById('cal-next-month').addEventListener('click', () => {
            viewMonth++;
            if (viewMonth > 11) {
                viewMonth = 0;
                viewYear++;
            }
            loadMonthHighlights();
        });

        document.getElementById('cal-today-btn').addEventListener('click', () => {
            const now = new Date();
            if (isDirty && (
                now.getDate() !== selectedDate.day ||
                (now.getMonth() + 1) !== selectedDate.month ||
                now.getFullYear() !== selectedDate.year
            )) {
                if (!window.confirm('Tienes cambios sin guardar. ¿Deseas ir a hoy y descartarlos?')) {
                    return;
                }
            }
            viewYear = now.getFullYear();
            viewMonth = now.getMonth();
            loadMonthHighlights();
            selectDate(now.getFullYear(), now.getMonth() + 1, now.getDate());
        });

        function insertMarkdown(type) {
            const start = textarea.selectionStart;
            const end = textarea.selectionEnd;
            const text = textarea.value;
            const selected = text.substring(start, end);

            let before = '';
            let after = '';
            let placeholder = '';

            switch (type) {
                case 'bold':
                    before = '**'; after = '**'; placeholder = 'texto en negrita';
                    break;
                case 'italic':
                    before = '*'; after = '*'; placeholder = 'texto en cursiva';
                    break;
                case 'strike':
                    before = '~~'; after = '~~'; placeholder = 'texto tachado';
                    break;
                case 'h1':
                    before = '# '; placeholder = 'Título 1';
                    break;
                case 'h2':
                    before = '## '; placeholder = 'Título 2';
                    break;
                case 'h3':
                    before = '### '; placeholder = 'Título 3';
                    break;
                case 'ul':
                    before = '- '; placeholder = 'Elemento de lista';
                    break;
                case 'ol':
                    before = '1. '; placeholder = 'Elemento numerado';
                    break;
                case 'check':
                    before = '- [ ] '; placeholder = 'Tarea pendiente';
                    break;
                case 'quote':
                    before = '> '; placeholder = 'Cita';
                    break;
                case 'code':
                    if (selected.includes('\n')) {
                        before = '```\n'; after = '\n```'; placeholder = 'código';
                    } else {
                        before = '`'; after = '`'; placeholder = 'código';
                    }
                    break;
                case 'link':
                    before = '['; after = '](https://)'; placeholder = 'texto del enlace';
                    break;
            }

            const contentToInsert = selected || placeholder;
            const replacement = before + contentToInsert + after;

            textarea.value = text.substring(0, start) + replacement + text.substring(end);
            textarea.focus();

            const cursorStart = start + before.length;
            const cursorEnd = cursorStart + contentToInsert.length;
            textarea.setSelectionRange(cursorStart, cursorEnd);

            setDirty(textarea.value !== savedContent);
        }

        document.querySelectorAll('.diario-toolbar button[data-md]').forEach((btn) => {
            btn.addEventListener('click', () => {
                insertMarkdown(btn.getAttribute('data-md'));
            });
        });

        textarea.addEventListener('keydown', (e) => {
            if (e.ctrlKey || e.metaKey) {
                if (e.key.toLowerCase() === 'b') {
                    e.preventDefault();
                    insertMarkdown('bold');
                } else if (e.key.toLowerCase() === 'i') {
                    e.preventDefault();
                    insertMarkdown('italic');
                } else if (e.key.toLowerCase() === 's') {
                    e.preventDefault();
                    if (!btnSave.disabled) {
                        btnSave.click();
                    }
                }
            }
        });

        loadMonthHighlights();
        selectDate(selectedDate.year, selectedDate.month, selectedDate.day);
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', initDiario);
    } else {
        initDiario();
    }
})();
