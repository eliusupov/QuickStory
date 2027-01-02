using System.Collections.Concurrent;
using System.Diagnostics;
using System.Drawing.Imaging;
using MapleLib.WzLib;
using MapleLib.WzLib.WzProperties;

var web = Path.GetFullPath(Path.Combine(AppContext.BaseDirectory, "..", "..", "..", ".."));
var client = Path.GetFullPath(Path.Combine(web, "..", "..", ".."));
var v84 = Path.GetFullPath(Path.Combine(web, "..", "..", "porting-resources", "wz-data", "v84"));
var outRoot = Path.Combine(web, "static", "img");
var report = new ConcurrentQueue<string>();
var clock = Stopwatch.StartNew();

Parallel.ForEach(new[] { "Item", "Character", "Mob", "Npc", "Map" }, new ParallelOptions { MaxDegreeOfParallelism = 6 }, name =>
{
    using var main = Open(Path.Combine(client, name + ".wz"));
    WzFile old = null;
    var touched = new HashSet<WzImage>();

    WzImage Image(WzFile f, string path)
    {
        WzObject o = f.WzDirectory;
        foreach (var part in path.Split('/'))
            o = (o as WzDirectory)?[part];
        if (o is not WzImage img) return null;
        if (!img.Parsed && !img.ParseImage()) throw new Exception("parse failed " + path);
        touched.Add(img);
        return img;
    }

    WzCanvasProperty Canvas(WzFile f, WzObject o)
    {
        for (int hop = 0; hop < 8; hop++)
        {
            if (o is WzUOLProperty uol) { o = uol.LinkValue; continue; }
            if (o is not WzCanvasProperty c) return null;
            if (c["_inlink"] is WzStringProperty i) o = c.ParentImage.GetFromPath(i.Value);
            else if (c["_outlink"] is WzStringProperty x)
            {
                var path = x.Value[(x.Value.IndexOf('/') + 1)..];
                int cut = path.IndexOf(".img/") + 4;
                o = cut < 4 ? null : Image(f, path[..cut])?.GetFromPath(path[(cut + 1)..]);
            }
            else return c;
        }
        return null;
    }

    WzCanvasProperty First(WzFile f, IEnumerable<WzImageProperty> props)
    {
        foreach (var p in props ?? Enumerable.Empty<WzImageProperty>())
        {
            var c = p is WzCanvasProperty or WzUOLProperty ? Canvas(f, p) : null;
            c ??= p is WzSubProperty ? First(f, p.WzProperties) : null;
            if (c != null) return c;
        }
        return null;
    }

    WzCanvasProperty Icon(WzFile f, WzImageProperty info) =>
        Canvas(f, info?["icon"]) ?? Canvas(f, info?["iconRaw"]);

    WzCanvasProperty Sprite(WzFile f, string id, string[] actions)
    {
        var chain = new List<WzImage>();
        for (var img = Image(f, id + ".img"); img != null && !chain.Contains(img);)
        {
            chain.Add(img);
            var link = (img["info"]?["link"])?.GetString();
            img = link == null ? null : Image(f, link.PadLeft(7, '0') + ".img");
        }
        foreach (var img in chain)
            foreach (var a in actions)
                if (img[a] is { } act && (Canvas(f, act["0"]) ?? First(f, act.WzProperties)) is { } c) return c;
        foreach (var img in chain)
            if ((First(f, img.WzProperties.Where(p => p.Name != "info")) ?? First(f, img.WzProperties)) is { } c) return c;
        return null;
    }

    WzCanvasProperty Minimap(WzFile f, string id)
    {
        var seen = new HashSet<string>();
        while (id != null && seen.Add(id))
        {
            var img = Image(f, $"Map/Map{id[0]}/{id}.img");
            if (Canvas(f, img?["miniMap"]?["canvas"]) is { } c) return c;
            id = img?["info"]?["link"]?.GetString()?.PadLeft(9, '0');
        }
        return null;
    }

    void Run(string folder, List<(string file, Func<WzFile, WzCanvasProperty> find)> entries)
    {
        var dir = Path.Combine(outRoot, folder);
        Directory.CreateDirectory(dir);
        int written = 0, fallback = 0;
        var missing = new Dictionary<string, List<string>>();
        foreach (var (file, find) in entries)
        {
            var why = Save(main, find, Path.Combine(dir, file + ".png"));
            if (why != null)
            {
                old ??= Open(Path.Combine(v84, name + ".wz"));
                if (Save(old, find, Path.Combine(dir, file + ".png")) == null) { why = null; fallback++; }
            }
            if (why == null) written++;
            else
            {
                if (!missing.TryGetValue(why, out var l)) missing[why] = l = new();
                l.Add(file);
            }
            if (touched.Count < 12) continue;
            foreach (var img in touched) img.UnparseImage();
            touched.Clear();
        }
        var lines = $"{folder}: {written}/{entries.Count} written ({fallback} from v84)";
        foreach (var (why, l) in missing) lines += $"\n  missing {l.Count} [{why}] e.g. {string.Join(" ", l.Take(8))}";
        report.Enqueue(lines);
    }

    string Save(WzFile f, Func<WzFile, WzCanvasProperty> find, string path)
    {
        try
        {
            var c = find(f);
            if (c == null) return "no canvas";
            using var bmp = c.GetBitmap();
            if (bmp == null) return "decode returned null";
            bmp.Save(path, ImageFormat.Png);
            return null;
        }
        catch (Exception ex) { return ex.GetType().Name + ": " + ex.Message; }
    }

    static bool Num(string s) => s.Length > 0 && s.All(char.IsAsciiDigit);
    static string Stem(string s) => s.EndsWith(".img") ? s[..^4] : s;
    static string Trim(string s) => s.TrimStart('0') is { Length: > 0 } t ? t : "0";
    IEnumerable<WzImage> Numbered(WzDirectory d) => d.WzImages.Where(i => Num(Stem(i.Name)));

    var root = main.WzDirectory;
    var list = new List<(string, Func<WzFile, WzCanvasProperty>)>();
    switch (name)
    {
        case "Item":
            foreach (var cat in root.WzDirectories)
                foreach (var img in Numbered(cat).ToList())
                {
                    var path = cat.Name + "/" + img.Name;
                    if (cat.Name == "Pet") { list.Add((Trim(Stem(img.Name)), f => Icon(f, Image(f, path)?["info"]))); continue; }
                    foreach (var id in Image(main, path).WzProperties.Select(p => p.Name).Where(Num).ToList())
                        list.Add((Trim(id), f => Icon(f, Image(f, path)?[id]?["info"])));
                    img.UnparseImage();
                }
            touched.Clear();
            Run("item", list);
            break;
        case "Character":
            foreach (var cat in root.WzDirectories.Where(d => d.Name is not ("Hair" or "Face" or "Afterimage")))
                foreach (var img in Numbered(cat))
                {
                    var path = cat.Name + "/" + img.Name;
                    list.Add((Trim(Stem(img.Name)), f => Icon(f, Image(f, path)?["info"])));
                }
            // Same output folder as Item, ids don't overlap.
            Run("item", list);
            break;
        case "Mob" or "Npc":
            var actions = name == "Mob" ? new[] { "stand", "fly", "move" } : new[] { "stand" };
            foreach (var img in Numbered(root))
            {
                var id = Stem(img.Name);
                list.Add((Trim(id), f => Sprite(f, id, actions)));
            }
            Run(name.ToLower(), list);
            break;
        case "Map":
            foreach (var d in ((WzDirectory)root["Map"]).WzDirectories)
                foreach (var img in Numbered(d))
                {
                    var id = Stem(img.Name);
                    list.Add((Trim(id), f => Minimap(f, id)));
                }
            Run("minimap", list);
            var marks = Image(main, "MapHelper.img")["mark"].WzProperties.Select(p => p.Name).ToList();
            Run("mark", marks.Select(m => (m, (Func<WzFile, WzCanvasProperty>)(f => Canvas(f, Image(f, "MapHelper.img")?["mark"]?[m])))).ToList());
            break;
    }
    old?.Dispose();
});

foreach (var line in report.OrderBy(l => l)) Console.WriteLine(line);
Console.WriteLine($"{clock.Elapsed.TotalSeconds:F0} s");

static WzFile Open(string path)
{
    foreach (var ver in new[] { WzMapleVersion.GMS, WzMapleVersion.BMS, WzMapleVersion.EMS })
    {
        var f = new WzFile(path, -1, ver);
        try { if (f.ParseWzFile() == WzFileParseStatus.Success) return f; }
        catch { }
        f.Dispose();
    }
    throw new Exception("cannot open " + path);
}
