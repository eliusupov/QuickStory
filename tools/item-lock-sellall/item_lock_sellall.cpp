// item-lock-sellall: right-click an inventory item to lock/unlock it, and a SELL ALL button on every NPC shop.
//
// Lock: sends QS_ITEM_LOCK (0x7FF0) {byte tab, short slot}; the server flips the item's LOCK flag (the v84
// Item Guard seal) and re-sends the item. The client already draws its padlock for that flag
// (0x5E8083 draws the canvas cached at +0x17C when the item's vfunc +4 says protected) and already refuses
// to sell it by hand (0x778CB8).
// Sell All: sums the open sell tab's list as the client built it, asks with the client's own Yes/No dialog,
// then sends NPC_SHOP (0x3D) mode 4 {byte tab, short n, n x (short slot, int itemId)}; the server re-checks
// each item and answers with one shop result, exactly like a single sale.
//
// v84 addresses, read from tools/v84/v84_mem.bin:
//   CUIItem (inventory) [0xC46C28]: msg vtable 0xB8CA6C, OnMouseButton 0x84873D; slot hit-test 0x848EAA(x, y)
//     on the main object (msg - 4); open tab at main+0x5FC
//   CShopDlg: main vtable 0xB4FB50 (Draw 0x777054), msg vtable 0xB4FB04 (OnMouseButton 0x7763C4, OnMouseMove
//     0x77647B); sell list main+0xD4 (0x48-byte entries: +0 secure id, +0xC slot, +0x18 price, +0x34 qty),
//     tab control main+0xA4 (+0x3C index), request pending main+0xFC; buttons EXIT (142,15) and SELL (372,35)
//   0x4267FF CWvsContext -> CharacterData, 0x428D56 GetItem(type, pos), 0x429231 secure int get
//   0x703CFA COutPacket, 0x40661F/0x428A68/0x40667C Encode1/2/4, 0x49B28C send ([0xC40C64]), 0x4297E5 free
//   0x426740 window canvas; canvas vtable +0x8C fill rect, +0x98 draw text; 0x9CAC2A basic font (type 0 = white
//   12px); font vtable +0x1C text width; 0xA2874F invalidate; 0x4150D8 ZXString assign;
//   0x9D3ABC Yes/No (6 = yes), 0x9D389C notice
#include <windows.h>
#include <oleauto.h>
#include <stdio.h>

namespace {
const DWORD VT_INV_BUTTON = 0xB8CA74, VT_SHOP_DRAW = 0xB4FB7C, VT_SHOP_BUTTON = 0xB4FB0C, VT_SHOP_MOVE = 0xB4FB10;
const DWORD INV_BUTTON = 0x84873D, SHOP_DRAW = 0x777054, SHOP_BUTTON = 0x7763C4, SHOP_MOVE = 0x77647B;
const unsigned short OP_LOCK = 0x7FF0, OP_SHOP = 0x3D;
const int BX = 372, BY = 15, BW = 80, BH = 18;

struct ZRef { void* head; void* p; };

typedef int(__thiscall* HitTest_t)(void*, int, int);
typedef ZRef*(__thiscall* CharData_t)(void*, ZRef*);
typedef ZRef*(__thiscall* GetItem_t)(void*, ZRef*, int, int);
typedef void(__thiscall* Release_t)(ZRef*);
typedef int(__thiscall* Get_t)(void*);
typedef void(__thiscall* Ctor_t)(void*, int);
typedef void(__thiscall* Enc_t)(void*, int);
typedef void(__thiscall* Send_t)(void*, void*);
typedef void(__thiscall* Free_t)(void*);
typedef ULONG(__stdcall* ComRelease_t)(void*);
typedef void(__thiscall* Canvas_t)(void*, void**);
typedef void(__cdecl* Font_t)(void**, int);
typedef void(__thiscall* Invalidate_t)(void*, int);
typedef void(__thiscall* Assign_t)(char**, const char*, int);
typedef int(__cdecl* Dialog_t)(char*, int, int, int, int);
typedef void(__thiscall* Draw_t)(void*, void*);
typedef int(__thiscall* Button_t)(void*, int, int, int, int);
typedef int(__thiscall* Move_t)(void*, int, int);

const HitTest_t HitTest = (HitTest_t)0x848EAA;
const CharData_t CharData = (CharData_t)0x4267FF;
const GetItem_t GetItem = (GetItem_t)0x428D56;
const Release_t ReleaseCd = (Release_t)0x4294AB, ReleaseItem = (Release_t)0x4293B5;
const Get_t SecureGet = (Get_t)0x429231;
const Ctor_t PacketCtor = (Ctor_t)0x703CFA;
const Enc_t Enc1 = (Enc_t)0x40661F, Enc2 = (Enc_t)0x428A68, Enc4 = (Enc_t)0x40667C;
const Send_t Send = (Send_t)0x49B28C;
const Free_t PacketFree = (Free_t)0x4297E5;
const Canvas_t GetCanvas = (Canvas_t)0x426740;
const Font_t BasicFont = (Font_t)0x9CAC2A;
const Invalidate_t Invalidate = (Invalidate_t)0xA2874F;
const Assign_t Assign = (Assign_t)0x4150D8;
const Dialog_t YesNo = (Dialog_t)0x9D3ABC, Notice = (Dialog_t)0x9D389C;

bool g_hover, g_down;

void** vt(void* o) { return *(void***)o; }
int at(void* o, int off) { return *(int*)((char*)o + off); }

struct Packet {
    alignas(8) unsigned char b[0x20];
    explicit Packet(int op) { PacketCtor(b, op); }
    ~Packet() { PacketFree(b + 4); }
    void send() { Send(*(void**)0xC40C64, b); }
};

// The item now in (tab, slot), or 0; the caller releases z.
void* item(ZRef& z, int tab, int slot) {
    ZRef cd = {0, 0};
    CharData(*(void**)0xC40C68, &cd);
    void* chr = cd.p;
    ReleaseCd(&cd);
    z.head = z.p = 0;
    return chr ? (GetItem(chr, &z, tab, slot), z.p) : 0;
}

int __fastcall invButton(void* self, void*, int msg, int wp, int x, int y) {
    if (msg == WM_RBUTTONUP && *(void**)0xC40C68) {
        void* main = (char*)self - 4;
        int slot = HitTest(main, x, y), tab = at(main, 0x5FC);
        ZRef z;
        if (slot > 0 && item(z, tab, slot)) {
            ReleaseItem(&z);
            Packet p(OP_LOCK);
            Enc1(p.b, tab);
            Enc2(p.b, slot);
            p.send();
            return 0;
        }
    }
    return ((Button_t)INV_BUTTON)(self, msg, wp, x, y);
}

bool inButton(int x, int y) { return x >= BX && x < BX + BW && y >= BY && y < BY + BH; }
int sellTab(void* shop) {
    void* tabs = *(void**)((char*)shop + 0xA4);
    return tabs ? at(tabs, 0x3C) + 1 : 5;
}
bool busy(void* shop) { return at(shop, 0xFC) != 0 || sellTab(shop) == 5; }

void dialog(Dialog_t f, const char* text, int* result) {
    char* z = 0;
    Assign(&z, text, -1);
    int r = f(z, 0, 0, 0, 0); // takes the string
    if (result) *result = r;
}

void commas(char* out, long long v) {
    char t[32];
    int n = sprintf(t, "%lld", v), o = 0;
    for (int i = 0; i < n; i++) {
        if (i && (n - i) % 3 == 0) out[o++] = ',';
        out[o++] = t[i];
    }
    out[o] = 0;
}

void sellAll(void* shop) {
    static const char* NAMES[] = {"", "Equip", "Use", "Set-up", "Etc", "Cash"};
    int tab = sellTab(shop);
    char* list = *(char**)((char*)shop + 0xD4);
    int count = list ? ((int*)list)[-1] : 0, n = 0;
    static short slots[256];
    static int ids[256];
    long long total = 0;
    for (int i = 0; i < count && n < 256; i++) {
        char* e = list + i * 0x48;
        int id = SecureGet(e), slot = at(e, 0xC), price = at(e, 0x18), kind = id / 10000;
        if (price <= 0 || kind == 207 || kind == 233) continue; // stars and bullets stay
        ZRef z;
        void* it = item(z, tab, slot);
        bool ok = it && SecureGet((char*)it + 0xC) == id && !((Get_t)vt(it)[1])(it);
        int qty = ok ? ((Get_t)vt(it)[8])(it) : 0;
        if (it) ReleaseItem(&z);
        if (!ok || qty <= 0) continue;
        slots[n] = (short)slot;
        ids[n++] = id;
        total += (long long)price * qty;
    }
    char text[512], money[32];
    if (n == 0) {
        sprintf(text, "There is nothing to sell in your %s tab.\r\nLocked items, stars and bullets are kept.", NAMES[tab]);
        dialog(Notice, text, 0);
        return;
    }
    commas(money, total);
    sprintf(text, "You are going to sell %d item%s from your %s tab for %s mesos.\r\n"
                  "Locked items, stars and bullets are kept.\r\nAre you sure?",
            n, n == 1 ? "" : "s", NAMES[tab], money);
    int r = 0;
    dialog(YesNo, text, &r);
    if (r != 6 || busy(shop)) return;
    Packet p(OP_SHOP);
    Enc1(p.b, 4);
    Enc1(p.b, tab);
    Enc2(p.b, n);
    for (int i = 0; i < n; i++) {
        Enc2(p.b, slots[i]);
        Enc4(p.b, ids[i]);
    }
    p.send();
    *(int*)((char*)shop + 0xFC) = 1; // as the client's own Sell does: the server's one result clears it
}

// Gr2D's COM methods: the stack is restored after the call whatever the callee pops.
HRESULT comcall(void* fn, const void* args, int bytes) {
    HRESULT r;
    __asm {
        mov ebx, esp
        sub esp, bytes
        mov edi, esp
        mov esi, args
        mov ecx, bytes
        rep movsb
        call fn
        mov esp, ebx
        mov r, eax
    }
    return r;
}

#pragma pack(push, 1)
struct FillArgs { void* self; int x, y, w, h; unsigned argb; };
struct TextArgs { void* self; int x, y; BSTR s; void* font; VARIANT a, b; int* out; };
struct WidthArgs { void* self; BSTR s; VARIANT a; int* out; };
#pragma pack(pop)

void fill(void* canvas, int x, int y, int w, int h, unsigned argb) {
    FillArgs a = {canvas, x, y, w, h, argb};
    comcall(vt(canvas)[0x8C / 4], &a, sizeof a);
}

void text(void* canvas, void* font, BSTR s, int x, int y) {
    int out = 0;
    TextArgs a = {canvas, x, y, s, font, *(VARIANT*)0xC4F9D8, *(VARIANT*)0xC4F9D8, &out}; // vtMissing
    comcall(vt(canvas)[0x98 / 4], &a, sizeof a);
}

int width(void* font, BSTR s) {
    int w = 0;
    WidthArgs a = {font, s, *(VARIANT*)0xC4F9D8, &w};
    comcall(vt(font)[0x1C / 4], &a, sizeof a);
    return w;
}

void __fastcall shopDraw(void* self, void*, void* rc) {
    ((Draw_t)SHOP_DRAW)(self, rc);
    void* canvas = 0;
    GetCanvas(self, &canvas);
    if (!canvas) return;
    bool off = busy(self);
    unsigned edge = off ? 0xFF6E6E6E : 0xFF7A3F06;
    unsigned face = off ? 0xFFA0A0A0 : g_down && g_hover ? 0xFFC0670F : g_hover ? 0xFFF5A33C : 0xFFE88A1A;
    fill(canvas, BX, BY, BW, BH, edge);
    fill(canvas, BX + 1, BY + 1, BW - 2, BH - 2, face);
    if (!off) fill(canvas, BX + 1, BY + 1, BW - 2, 1, g_down && g_hover ? 0xFF8F4A08 : 0xFFFFD08A);
    void* font = 0;
    BasicFont(&font, 0);
    if (font) {
        BSTR s = SysAllocString(L"SELL ALL");
        int w = width(font, s);
        int dy = g_down && g_hover ? 1 : 0;
        text(canvas, font, s, BX + (BW - w) / 2, BY + 3 + dy);
        SysFreeString(s);
        ((ComRelease_t)vt(font)[2])(font);
    }
    ((ComRelease_t)vt(canvas)[2])(canvas);
}

void redraw(void* main) { Invalidate(main, 0); }

int __fastcall shopMove(void* self, void*, int x, int y) {
    void* main = (char*)self - 4;
    bool h = inButton(x, y);
    if (h != g_hover) {
        g_hover = h;
        if (!h) g_down = false;
        redraw(main);
    }
    return ((Move_t)SHOP_MOVE)(self, x, y);
}

int __fastcall shopButton(void* self, void*, int msg, int wp, int x, int y) {
    void* main = (char*)self - 4;
    // acts on press: not every window is sent the button-up
    if ((msg == WM_LBUTTONDOWN || msg == WM_LBUTTONDBLCLK) && inButton(x, y)) {
        if (msg == WM_LBUTTONDOWN && !busy(main)) {
            g_down = g_hover = true;
            redraw(main);
            sellAll(main);
            g_down = false;
            redraw(main);
        }
        return 0;
    }
    return ((Button_t)SHOP_BUTTON)(self, msg, wp, x, y);
}

void put(DWORD at, DWORD v) {
    DWORD old;
    VirtualProtect((void*)at, 4, PAGE_EXECUTE_READWRITE, &old);
    *(DWORD*)at = v;
    VirtualProtect((void*)at, 4, old, &old);
}
}

BOOL APIENTRY DllMain(HMODULE h, DWORD reason, LPVOID) {
    if (reason != DLL_PROCESS_ATTACH) return TRUE;
    DisableThreadLibraryCalls(h);
    if (*(DWORD*)VT_INV_BUTTON != INV_BUTTON || *(DWORD*)VT_SHOP_DRAW != SHOP_DRAW ||
        *(DWORD*)VT_SHOP_BUTTON != SHOP_BUTTON || *(DWORD*)VT_SHOP_MOVE != SHOP_MOVE) {
        return TRUE; // not the v84 client this was read from: leave it alone
    }
    put(VT_INV_BUTTON, (DWORD)&invButton);
    put(VT_SHOP_DRAW, (DWORD)&shopDraw);
    put(VT_SHOP_BUTTON, (DWORD)&shopButton);
    put(VT_SHOP_MOVE, (DWORD)&shopMove);
    return TRUE;
}
