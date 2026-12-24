#!/usr/bin/env python3
"""Ícone do MoneyTrack (dez/2026): carteira com nota, moeda e linha de alta, sigla MT no alto.

Um desenho-mestre em 120×120 (o aprovado pelo Rodrigo em 13/12/2026) e todos os formatos
saem daqui: página (favicon, apple-touch, manifest), PWA (raiz e teste/), Android (legado,
redondo e a frente do adaptativo, principal e piloto) e Windows (Tauri).

As letras viram CONTORNO (fontTools, Liberation Sans Bold) — o resultado não depende de
fonte instalada. Rasterização: rsvg-convert.

Uso: python3 icone/gera_icones.py <raiz do repositório>
"""
import os, subprocess, sys, io, math
from fontTools.ttLib import TTFont
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from PIL import Image

FONTE = "/usr/share/fonts/truetype/liberation/LiberationSans-Bold.ttf"
AZUL = {"fundo": "#2563eb", "aba": "#bfdbfe"}
AMBAR = {"fundo": "#d97706", "aba": "#fde68a"}
CENTRO = (60.0, 62.0)      # centro do desenho (letras + carteira), em unidades do mestre
RAIO = 56.0                # raio do círculo que contém o desenho inteiro (medido: mede_raio)


def letras(texto="MT", tam=28.0, cx=60.0, base=35.0):
    f = TTFont(FONTE)
    gs, cmap, upm = f.getGlyphSet(), f.getBestCmap(), f["head"].unitsPerEm
    k = tam / upm
    larg = sum(f["hmtx"][cmap[ord(c)]][0] for c in texto) * k
    x = cx - larg / 2
    caminhos = []
    for c in texto:
        nome = cmap[ord(c)]
        pen = SVGPathPen(gs)
        gs[nome].draw(TransformPen(pen, (k, 0, 0, -k, x, base)))
        caminhos.append(pen.getCommands())
        x += f["hmtx"][nome][0] * k
    return " ".join(caminhos)


MT = letras()


def arte(cor):
    """O desenho sem o fundo, em unidades do mestre (0..120)."""
    return f'''<path d="{MT}" fill="#ffffff"/>
<g transform="rotate(-10 56 62)"><rect x="31" y="49" width="50" height="27" rx="3" fill="#22c55e"/><circle cx="56" cy="62.5" r="6.5" fill="#15803d"/></g>
<circle cx="84" cy="58" r="10.5" fill="#fbbf24"/>
<circle cx="84" cy="58" r="6.5" fill="none" stroke="#b45309" stroke-width="2"/>
<rect x="24" y="64" width="72" height="46" rx="11" fill="#ffffff"/>
<rect x="72" y="75" width="28" height="22" rx="7" fill="{cor['aba']}"/>
<circle cx="82" cy="86" r="3.5" fill="{cor['fundo']}"/>
<path d="M33 100 L44 90 L53 95 L65 83" fill="none" stroke="#16a34a" stroke-width="3" stroke-linecap="round" stroke-linejoin="round"/>'''


def svg(cor, fundo="quadrado", raio_alvo=None, lado=120.0):
    """fundo: 'quadrado' (cantos 27/120), 'circulo', 'nenhum'.
    raio_alvo: se dado, o desenho é reescalado para caber num círculo desse raio (em
    unidades de `lado`), centrado — é a zona segura do adaptativo/maskable."""
    if fundo == "quadrado":
        bg = f'<rect width="{lado}" height="{lado}" rx="{lado*27/120:.3f}" fill="{cor["fundo"]}"/>'
    elif fundo == "circulo":
        bg = f'<circle cx="{lado/2}" cy="{lado/2}" r="{lado/2}" fill="{cor["fundo"]}"/>'
    else:
        bg = ""
    if raio_alvo is None:
        k, tx, ty = lado / 120.0, 0.0, 0.0
    else:
        k = raio_alvo / RAIO
        tx, ty = lado / 2 - CENTRO[0] * k, lado / 2 - CENTRO[1] * k
    return (f'<svg xmlns="http://www.w3.org/2000/svg" width="{lado}" height="{lado}" '
            f'viewBox="0 0 {lado} {lado}">{bg}<g transform="translate({tx:.4f} {ty:.4f}) '
            f'scale({k:.5f})">{arte(cor)}</g></svg>')


MT_PEQ = letras(tam=46.0, base=46.0)


def svg_peq(cor, lado=120.0):
    """Versão para 32 px ou menos (aba do navegador, barra de tarefas): MT grande, carteira e
    nota; sem moeda nem linha, que viram borrão nesse tamanho."""
    k = lado / 120.0
    return (f'<svg xmlns="http://www.w3.org/2000/svg" width="{lado}" height="{lado}" viewBox="0 0 {lado} {lado}">'
            f'<rect width="{lado}" height="{lado}" rx="{27*k:.3f}" fill="{cor["fundo"]}"/><g transform="scale({k:.5f})">'
            f'<path d="{MT_PEQ}" fill="#ffffff"/>'
            f'<g transform="rotate(-10 60 66)"><rect x="34" y="52" width="52" height="22" rx="3" fill="#22c55e"/></g>'
            f'<rect x="20" y="66" width="80" height="38" rx="10" fill="#ffffff"/>'
            f'<rect x="74" y="76" width="30" height="20" rx="6" fill="{cor["aba"]}"/></g></svg>')


def ico(imgs, caminho):
    """.ico com uma imagem PNG por tamanho (cada tamanho com o seu desenho)."""
    import struct
    dados = []
    for im in imgs:
        b = io.BytesIO(); im.save(b, "PNG"); dados.append((im.size[0], b.getvalue()))
    cab = struct.pack("<HHH", 0, 1, len(dados))
    off = 6 + 16 * len(dados); ent = b""; corpo = b""
    for px, d in dados:
        ent += struct.pack("<BBBBHHII", px % 256, px % 256, 0, 0, 1, 32, len(d), off + len(corpo))
        corpo += d
    with open(caminho, "wb") as fh:
        fh.write(cab + ent + corpo)


def png(svg_txt, px):
    r = subprocess.run(["rsvg-convert", "-w", str(px), "-h", str(px), "-f", "png"],
                       input=svg_txt.encode(), capture_output=True, check=True)
    return Image.open(io.BytesIO(r.stdout)).convert("RGBA")


def grava(img, caminho):
    os.makedirs(os.path.dirname(caminho) or ".", exist_ok=True)
    img.save(caminho)


def mede_raio():
    """Confere RAIO: maior distância de pixel desenhado ao CENTRO, no mestre a 1200 px."""
    im = png(svg(AZUL, fundo="nenhum", lado=120.0), 1200)
    a = im.getchannel("A").load()
    m = 0.0
    for y in range(0, 1200, 2):
        for x in range(0, 1200, 2):
            if a[x, y] > 8:
                m = max(m, math.hypot(x / 10 - CENTRO[0], y / 10 - CENTRO[1]))
    return m


def gera(raiz):
    r = mede_raio()
    assert r <= RAIO + 0.5, f"o desenho passou do RAIO declarado: {r:.2f} > {RAIO}"
    out = {}
    # ── Página e PWA. Manifest = "any maskable": o desenho dentro da zona segura (40%).
    for nome, cor in (("", AZUL), ("teste/", AMBAR)):
        for px in (192, 512):
            grava(png(svg(cor, raio_alvo=0.40 * 120 * 0.98), px), f"{raiz}/{nome}icon-{px}.png")
    pag = os.path.join(raiz, "icone", "pagina")
    for px in (16, 32):
        grava(png(svg_peq(AZUL), px), f"{pag}/icon-{px}.png")
    grava(png(svg(AZUL), 180), f"{pag}/icon-180.png")
    for px in (192, 512):
        grava(png(svg(AZUL, raio_alvo=0.40 * 120 * 0.98), px), f"{pag}/icon-{px}.png")
    # ── Android. Densidades: mdpi 1×, hdpi 1,5×, xhdpi 2×, xxhdpi 3×, xxxhdpi 4×.
    dens = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}
    for sabor, cor in (("main", AZUL), ("piloto", AMBAR)):
        res = f"{raiz}/nativo/android/app/src/{sabor}/res"
        for d, f in dens.items():
            leg = round(48 * f)
            # legado (Android < 8): quadrado e redondo, desenho inteiro
            grava(png(svg(cor), leg), f"{res}/mipmap-{d}/ic_launcher.png")
            grava(png(svg(cor, fundo="circulo", raio_alvo=0.44 * 120), leg),
                  f"{res}/mipmap-{d}/ic_launcher_round.png")
            # frente do adaptativo: 108dp; zona segura = círculo de 66dp (raio 33 de 108).
            # 31 de 33: folga de 2dp para a máscara mais agressiva.
            fr = round(108 * f)
            grava(png(svg(cor, fundo="nenhum", raio_alvo=31 / 108 * 120), fr),
                  f"{res}/mipmap-{d}/ic_launcher_foreground.png")
    # ── Windows (Tauri): desenho inteiro, cantos transparentes.
    win = f"{raiz}/windows/src-tauri/icons"
    grava(png(svg_peq(AZUL), 32), f"{win}/32x32.png")
    grava(png(svg(AZUL), 128), f"{win}/128x128.png")
    grava(png(svg(AZUL), 256), f"{win}/128x128@2x.png")
    grava(png(svg(AZUL), 512), f"{win}/icon.png")
    ico([png(svg(AZUL), 256), png(svg(AZUL), 128), png(svg(AZUL), 64), png(svg(AZUL), 48),
         png(svg_peq(AZUL), 32), png(svg_peq(AZUL), 24), png(svg_peq(AZUL), 16)], f"{win}/icon.ico")
    ico([png(svg(AZUL), 256), png(svg(AZUL), 48), png(svg_peq(AZUL), 32), png(svg_peq(AZUL), 16)],
        f"{raiz}/icone/MoneyTrack.ico")
    # ── Microsoft Store (pacote MSIX, windows/store/Assets): os nomes são os do AppxManifest.xml.
    loja = f"{raiz}/windows/store/Assets"
    os.makedirs(loja, exist_ok=True)
    grava(png(svg(AZUL), 50), f"{loja}/StoreLogo.png")
    grava(png(svg(AZUL), 44), f"{loja}/Square44x44Logo.png")
    grava(png(svg(AZUL), 150), f"{loja}/Square150x150Logo.png")
    larga = Image.new("RGBA", (310, 150), AZUL["fundo"])
    larga.paste(png(svg(AZUL, fundo="nenhum"), 150), (80, 0), png(svg(AZUL, fundo="nenhum"), 150))
    grava(larga, f"{loja}/Wide310x150Logo.png")
    # mestre em SVG, para referência
    with open(f"{raiz}/icone/MoneyTrack.svg", "w") as fh:
        fh.write(svg(AZUL))
    with open(f"{raiz}/icone/MoneyTrack-TESTE.svg", "w") as fh:
        fh.write(svg(AMBAR))
    print(f"raio medido {r:.2f} (declarado {RAIO})")


if __name__ == "__main__":
    gera(sys.argv[1] if len(sys.argv) > 1 else ".")
