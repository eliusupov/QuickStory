// equip-range-tooltip: equip tooltip stat lines show the item's fresh-drop roll range, e.g. "DEX : +2 (1-3)",
// the bracket in the tooltip's regular (non-bold) white font next to the bold value.
//
// Range = server ItemInformationProvider.getRandStat on the WZ base value b:
//   r = min(ceil(b * 0.1), cap), cap 10 for HP/MP/W.DEF/M.DEF and 5 otherwise; range b-r ~ b+r.
// Shown whenever b != 0 and r > 0, also for a scrolled value outside it.
//
// v84 addresses, read from tools/v84/v84_mem.bin:
//   0x9226CB equip stat block (thiscall, GW_ItemSlotEquip* in edi); per stat it calls
//   0x91D493 add stat line (thiscall, mode, value, ZXString label, flag; ret 0x10), which formats the value with
//   0x447019 ZXString format (cdecl, out, fmt, ...) at 0x91D4E0 (mode 1/2, " %d") and 0x91D542 (mode 0, " +%d")
//   0x429231 secure int get (item id at item+0xC); 0x5DBEFA CItemInfo::GetEquipItem ([0xC40C28], id) -> EQUIPITEM*
//   EQUIPITEM secure shorts (0x4775A6 read, cdecl (field, field+4)) at incSTR 0xAC .. incJump 0x11C (loader 0x5DC3B2)
// Drawing: 0x92A4F3 draws the tooltip's lines (CUIToolTip in edi); 0x92AA99 draws a line's value with
//   0x4282A1 canvas DrawText (thiscall, x, y, _bstr_t by value, IWzFont*, VARIANT*, VARIANT*; ret 0x18).
//   Fonts built by the ctor 0x91A417: index 0x11 [+0x470] Tahoma 9 white "BA" (bold, the value font),
//   index 0x10 [+0x46C] Tahoma 9 white with no style (regular). 0x428322 font width (thiscall, _bstr_t, VARIANT*),
//   0x4265D1 _bstr_t from char*, 0x402EA5 _bstr_t release, 0xC4F9D8 vtMissing.
// The formatted value carries the bracket after a \x01 marker; the value draw splits it there.
#include <windows.h>
#include <math.h>

namespace {
const DWORD LINE = 0x91D493, FORMAT = 0x447019, FMT_SITES[2] = {0x91D4E0, 0x91D542};
const DWORD DRAW = 0x4282A1, DRAW_SITE = 0x92AA99;
const int N = 14;
// STR DEX INT LUK HP MP W.ATT M.ATT W.DEF M.DEF ACC AVOID SPEED JUMP (HANDS 0x922A73 is skipped: never rolled)
const DWORD SITES[N] = {0x92282F, 0x92285F, 0x92288F, 0x9228BF, 0x9228EF, 0x92291F, 0x922950,
                        0x922981, 0x9229B2, 0x9229E3, 0x922A13, 0x922A43, 0x922AA3, 0x922AD3};
const int OFF[N] = {0xAC, 0xB4, 0xBC, 0xC4, 0xCC, 0xD4, 0xDC, 0xE4, 0xEC, 0xF4, 0xFC, 0x104, 0x114, 0x11C};
const int CAP[N] = {5, 5, 5, 5, 10, 10, 5, 5, 10, 10, 5, 5, 5, 5};

typedef int(__thiscall* Line_t)(void*, int, int, int, int);
typedef void(__cdecl* Format_t)(void*, const char*, ...);
typedef int(__thiscall* SecureGet_t)(void*);
typedef char*(__thiscall* EquipInfo_t)(void*, int);
typedef short(__cdecl* Fuse_t)(void*, DWORD);
typedef int(__thiscall* Draw_t)(void*, int, int, void*, void*, void*, void*);
typedef int(__thiscall* Width_t)(void*, void*, void*);
typedef void*(__thiscall* Bstr_t)(void*, const char*);
typedef void(__thiscall* Release_t)(void*);

int g_stat;
char* g_item;
bool g_has;
int g_lo, g_hi;
char* g_tip;
unsigned char g_stubs[N + 1][32];

int roll(int b, int cap) {
    return b ? (int)fmin(ceil(b * 0.1), cap) : 0;
}

int __fastcall onLine(void* self, void*, int mode, int value, int label, int flag) {
    char* info = ((EquipInfo_t)0x5DBEFA)(*(void**)0xC40C28, ((SecureGet_t)0x429231)(g_item + 0xC));
    if (info) {
        char* f = info + OFF[g_stat];
        int b = ((Fuse_t)0x4775A6)(f, *(DWORD*)(f + 4)), r = roll(b, CAP[g_stat]);
        g_has = r > 0;
        g_lo = b - r;
        g_hi = b + r;
    }
    int ret = ((Line_t)LINE)(self, mode, value, label, flag);
    g_has = false;
    return ret;
}

void __cdecl onFormat(void* out, const char* fmt, int v) {
    if (!g_has) {
        ((Format_t)FORMAT)(out, fmt, v);
        return;
    }
    char f[64];
    lstrcpynA(f, fmt, 48);
    lstrcatA(f, "\x01 (%d-%d)");
    ((Format_t)FORMAT)(out, f, v, g_lo, g_hi);
}

void* bstr(const char* s) {
    void* b;
    ((Bstr_t)0x4265D1)(&b, s);
    return b;
}

int __fastcall onDraw(void* canvas, void*, int x, int y, void* text, void* font, void* v1, void* v2) {
    const wchar_t* w = text ? *(const wchar_t**)text : 0;
    int cut = -1, n = 0;
    for (; w && w[n] && n < 63; n++) {
        if (w[n] == 1 && cut < 0) {
            cut = n;
        }
    }
    if (cut < 0 || (w && w[n])) {
        return ((Draw_t)DRAW)(canvas, x, y, text, font, v1, v2);
    }
    char a[64], b[64];
    for (int i = 0; i < cut; i++) {
        a[i] = (char)w[i];
    }
    a[cut] = 0;
    for (int i = cut + 1; i <= n; i++) {
        b[i - cut - 1] = (char)w[i];
    }
    ((Release_t)0x402EA5)(text);
    void* regular = *(void**)(g_tip + 0x46C);
    int width = ((Width_t)0x428322)(font, bstr(a), (void*)0xC4F9D8);
    ((Draw_t)DRAW)(canvas, x, y, bstr(a), font, v1, v2);
    return ((Draw_t)DRAW)(canvas, x + width, y, bstr(b), regular ? regular : font, v1, v2);
}

bool calls(DWORD at, DWORD target) {
    return *(unsigned char*)at == 0xE8 && at + 5 + *(DWORD*)(at + 1) == target;
}

void retarget(DWORD at, const void* to) {
    DWORD rel = (DWORD)to - (at + 5), old;
    VirtualProtect((void*)(at + 1), 4, PAGE_EXECUTE_READWRITE, &old);
    *(DWORD*)(at + 1) = rel;
    VirtualProtect((void*)(at + 1), 4, old, &old);
    FlushInstructionCache(GetCurrentProcess(), (void*)at, 5);
}
}

BOOL APIENTRY DllMain(HMODULE h, DWORD reason, LPVOID) {
    if (reason != DLL_PROCESS_ATTACH) {
        return TRUE;
    }
    DisableThreadLibraryCalls(h);
    for (int i = 0; i < N; i++) {
        if (!calls(SITES[i], LINE)) {
            return TRUE; // not the v84 client this was read from: leave it alone
        }
    }
    if (!calls(FMT_SITES[0], FORMAT) || !calls(FMT_SITES[1], FORMAT) || !calls(DRAW_SITE, DRAW)) {
        return TRUE;
    }
    DWORD old;
    VirtualProtect(g_stubs, sizeof g_stubs, PAGE_EXECUTE_READWRITE, &old);
    for (int i = 0; i < N; i++) {
        // mov [g_stat], i ; mov [g_item], edi ; jmp onLine
        unsigned char* s = g_stubs[i];
        s[0] = 0xC7, s[1] = 0x05, *(DWORD*)(s + 2) = (DWORD)&g_stat, *(DWORD*)(s + 6) = i;
        s[10] = 0x89, s[11] = 0x3D, *(DWORD*)(s + 12) = (DWORD)&g_item;
        s[16] = 0xE9, *(DWORD*)(s + 17) = (DWORD)&onLine - (DWORD)(s + 21);
        retarget(SITES[i], s);
    }
    // mov [g_tip], edi ; jmp onDraw
    unsigned char* d = g_stubs[N];
    d[0] = 0x89, d[1] = 0x3D, *(DWORD*)(d + 2) = (DWORD)&g_tip;
    d[6] = 0xE9, *(DWORD*)(d + 7) = (DWORD)&onDraw - (DWORD)(d + 11);
    retarget(DRAW_SITE, d);
    retarget(FMT_SITES[0], &onFormat);
    retarget(FMT_SITES[1], &onFormat);
    return TRUE;
}
