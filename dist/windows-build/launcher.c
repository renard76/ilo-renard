/*
 * Lanceur natif Windows de « iLO Renard » (sous-système graphique : aucune fenêtre de console).
 *
 * Sans argument : démarre  <dossier de l'exe>\runtime\bin\javaw.exe -jar <dossier>\app\iLO-Renard-Desktop-*.jar
 * Avec des arguments (--help, --version, --config-dir...) : l'application n'ouvre alors aucune fenêtre ; le lanceur
 * utilise java.exe, se rattache à la console de l'appelant (cmd.exe, PowerShell) et attend la fin du processus pour
 * renvoyer son code de sortie.
 *
 * Tous les chemins sont relatifs à l'emplacement de l'exécutable : le dossier peut être déplacé.
 * Compilation : voir dist/build-windows.sh (x86_64-w64-mingw32-gcc -municode -mwindows).
 */
#ifndef UNICODE
#define UNICODE
#endif
#ifndef _UNICODE
#define _UNICODE
#endif
#include <windows.h>
#include <shellapi.h>
#include <stdio.h>
#include <stdlib.h>
#include <wchar.h>

#define TITLE L"iLO Renard"

static void fail(const wchar_t *msg)
{
    MessageBoxW(NULL, msg, TITLE, MB_OK | MB_ICONERROR);
}

static void fail2(const wchar_t *format, const wchar_t *arg)
{
    size_t n = wcslen(format) + wcslen(arg) + 16;
    wchar_t *buf = (wchar_t *)malloc(n * sizeof(wchar_t));
    if (!buf) {
        fail(format);
        return;
    }
    _snwprintf(buf, n, format, arg);
    buf[n - 1] = 0;
    fail(buf);
    free(buf);
}

/* Chaîne dynamique de caractères larges. */
typedef struct {
    wchar_t *s;
    size_t len;
    size_t cap;
} wbuf;

static int wb_reserve(wbuf *b, size_t extra)
{
    if (b->len + extra + 1 <= b->cap) {
        return 1;
    }
    size_t cap = b->cap ? b->cap : 256;
    while (cap < b->len + extra + 1) {
        cap *= 2;
    }
    wchar_t *n = (wchar_t *)realloc(b->s, cap * sizeof(wchar_t));
    if (!n) {
        return 0;
    }
    b->s = n;
    b->cap = cap;
    return 1;
}

static int wb_add(wbuf *b, const wchar_t *text, size_t n)
{
    if (!wb_reserve(b, n)) {
        return 0;
    }
    wmemcpy(b->s + b->len, text, n);
    b->len += n;
    b->s[b->len] = 0;
    return 1;
}

static int wb_adds(wbuf *b, const wchar_t *text)
{
    return wb_add(b, text, wcslen(text));
}

/* Ajoute un argument entre guillemets selon les règles de CommandLineToArgvW / CRT. */
static int wb_arg(wbuf *b, const wchar_t *a)
{
    if (b->len && !wb_adds(b, L" ")) {
        return 0;
    }
    if (!wb_adds(b, L"\"")) {
        return 0;
    }
    for (const wchar_t *p = a;; p++) {
        size_t backslashes = 0;
        while (*p == L'\\') {
            backslashes++;
            p++;
        }
        if (*p == 0) {
            for (size_t i = 0; i < backslashes * 2; i++) {
                if (!wb_adds(b, L"\\")) {
                    return 0;
                }
            }
            break;
        }
        if (*p == L'"') {
            for (size_t i = 0; i < backslashes * 2 + 1; i++) {
                if (!wb_adds(b, L"\\")) {
                    return 0;
                }
            }
            if (!wb_adds(b, L"\"")) {
                return 0;
            }
        } else {
            for (size_t i = 0; i < backslashes; i++) {
                if (!wb_adds(b, L"\\")) {
                    return 0;
                }
            }
            if (!wb_add(b, p, 1)) {
                return 0;
            }
        }
    }
    return wb_adds(b, L"\"");
}

static int exists(const wchar_t *path)
{
    return GetFileAttributesW(path) != INVALID_FILE_ATTRIBUTES;
}

/* Poignée standard utilisable, sinon la console de l'appelant (ou NUL). */
static HANDLE std_or_console(DWORD which, const wchar_t *consoleName, DWORD access, int consoleOk)
{
    HANDLE h = GetStdHandle(which);
    if (h != NULL && h != INVALID_HANDLE_VALUE) {
        SetHandleInformation(h, HANDLE_FLAG_INHERIT, HANDLE_FLAG_INHERIT);
        return h;
    }
    SECURITY_ATTRIBUTES sa;
    sa.nLength = sizeof(sa);
    sa.lpSecurityDescriptor = NULL;
    sa.bInheritHandle = TRUE;
    h = CreateFileW(consoleOk ? consoleName : L"NUL", access, FILE_SHARE_READ | FILE_SHARE_WRITE, &sa,
                    OPEN_EXISTING, 0, NULL);
    return h;
}

int WINAPI wWinMain(HINSTANCE inst, HINSTANCE prev, PWSTR cmdline, int show)
{
    (void)inst;
    (void)prev;
    (void)cmdline;
    (void)show;

    /* Dossier de l'exécutable. */
    DWORD cap = 1024, n;
    wchar_t *self = NULL;
    for (;;) {
        self = (wchar_t *)realloc(self, cap * sizeof(wchar_t));
        if (!self) {
            fail(L"Mémoire insuffisante.");
            return 1;
        }
        n = GetModuleFileNameW(NULL, self, cap);
        if (n == 0) {
            fail(L"Impossible de déterminer l'emplacement de iLO Renard.exe.");
            return 1;
        }
        if (n < cap - 1) {
            break;
        }
        cap *= 2;
    }
    wchar_t *slash = wcsrchr(self, L'\\');
    if (!slash) {
        fail(L"Chemin de l'exécutable invalide.");
        return 1;
    }
    *slash = 0; /* self = dossier */

    int argc = 0;
    wchar_t **argv = CommandLineToArgvW(GetCommandLineW(), &argc);
    if (!argv) {
        fail(L"Ligne de commande illisible.");
        return 1;
    }
    int console_mode = argc > 1;

    wbuf java = {0};
    wb_adds(&java, self);
    wb_adds(&java, console_mode ? L"\\runtime\\bin\\java.exe" : L"\\runtime\\bin\\javaw.exe");
    if (!java.s || !exists(java.s)) {
        fail2(L"Le runtime Java embarqué est introuvable :\n%s\n\nRéinstallez iLO Renard ou ré-extrayez l'archive "
              L"complète (le dossier « runtime » doit rester à côté de « iLO Renard.exe »).",
              java.s ? java.s : L"?");
        return 1;
    }

    /* JAR : app\iLO-Renard-Desktop-*.jar */
    wbuf pattern = {0};
    wb_adds(&pattern, self);
    wb_adds(&pattern, L"\\app\\iLO-Renard-Desktop-*.jar");
    WIN32_FIND_DATAW fd;
    HANDLE find = pattern.s ? FindFirstFileW(pattern.s, &fd) : INVALID_HANDLE_VALUE;
    if (find == INVALID_HANDLE_VALUE) {
        fail2(L"Le fichier de l'application est introuvable :\n%s\n\nRéinstallez iLO Renard ou ré-extrayez l'archive "
              L"complète.",
              pattern.s ? pattern.s : L"?");
        return 1;
    }
    FindClose(find);
    wbuf jar = {0};
    wb_adds(&jar, self);
    wb_adds(&jar, L"\\app\\");
    wb_adds(&jar, fd.cFileName);

    wbuf cmd = {0};
    int ok = wb_arg(&cmd, java.s) && wb_arg(&cmd, L"-jar") && wb_arg(&cmd, jar.s);
    for (int i = 1; ok && i < argc; i++) {
        ok = wb_arg(&cmd, argv[i]);
    }
    if (!ok) {
        fail(L"Mémoire insuffisante.");
        return 1;
    }

    STARTUPINFOW si;
    PROCESS_INFORMATION pi;
    ZeroMemory(&si, sizeof(si));
    ZeroMemory(&pi, sizeof(pi));
    si.cb = sizeof(si);
    DWORD flags = 0;
    BOOL inherit = FALSE;

    if (console_mode) {
        int attached = AttachConsole(ATTACH_PARENT_PROCESS) ? 1 : 0;
        si.dwFlags = STARTF_USESTDHANDLES;
        si.hStdInput = std_or_console(STD_INPUT_HANDLE, L"CONIN$", GENERIC_READ, attached);
        si.hStdOutput = std_or_console(STD_OUTPUT_HANDLE, L"CONOUT$", GENERIC_WRITE, attached);
        si.hStdError = std_or_console(STD_ERROR_HANDLE, L"CONOUT$", GENERIC_WRITE, attached);
        inherit = TRUE;
        if (!attached) {
            flags |= CREATE_NO_WINDOW;
        }
    }

    wchar_t *mutable_cmd = cmd.s; /* CreateProcessW peut modifier la ligne de commande */
    if (!CreateProcessW(java.s, mutable_cmd, NULL, NULL, inherit, flags, NULL, NULL, &si, &pi)) {
        wchar_t code[64];
        _snwprintf(code, 64, L"%lu", (unsigned long)GetLastError());
        code[63] = 0;
        fail2(L"Impossible de démarrer Java (code d'erreur Windows %s).", code);
        return 1;
    }
    CloseHandle(pi.hThread);
    DWORD exit_code = 0;
    if (console_mode) {
        WaitForSingleObject(pi.hProcess, INFINITE);
        GetExitCodeProcess(pi.hProcess, &exit_code);
    }
    CloseHandle(pi.hProcess);
    return (int)exit_code;
}
