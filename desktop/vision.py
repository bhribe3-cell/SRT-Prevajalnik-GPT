"""Streaming local subtitle OCR and masked MI-GAN repair for Windows."""
import os
import sys
import json
from pathlib import Path
from difflib import SequenceMatcher
from fractions import Fraction
import av
import numpy as np
from PIL import Image, ImageOps
from tesserocr import PyTessBaseAPI, PSM, RIL

LANG = dict(sl='slv', en='eng', de='deu', es='spa', ca='cat', it='ita', bs='bos',
            hr='hrv', sr='srp+srp_latn', fr='fra', ru='rus', uk='ukr', zh='chi_sim+chi_tra',
            auto='eng+slv+rus+chi_sim')


def notify(value):
    print("pct="+str(min(99, int(value))), flush=True)


def bitmap(src, api):
    rows = []
    for packet in src.demux(subtitles=0):
        if packet.pts is None:
            continue
        ms = round(1000*packet.pts*packet.time_base)
        if rows and ms > rows[-1][0]:
            rows[-1][1] = min(ms, rows[-1][1])
        for sub in packet.decode():
            data = np.frombuffer(bytes(sub.planes[0]), np.uint8).reshape(sub.height, -1)[:, :sub.width]
            background = np.bincount(data.flatten()).argmax()
            mask = Image.fromarray(np.where(data == background, 255, 0).astype('uint8'))
            api.SetImage(ImageOps.expand(mask, 12, 255))
            text = api.GetUTF8Text().strip()
            if not text:
                raise ValueError(f"OCR · {ms} ms")
            if rows and ms == rows[-1][0]:
                rows[-1][2] += '\n'+text
            else:
                rows.append([ms, ms+(round(1000*packet.duration*packet.time_base) if packet.duration else 5000), text])
    return rows


def region(bounds, w, h):
    if bounds == 'auto':
        return (0,h//2,w,h)
    x,y,a,b = map(int,bounds.split(','))
    if not (0 <= x < a <= 100 and 0 <= y < b <= 100):
        raise ValueError('x1,y1,x2,y2 · 0–100 %')
    return (w*x//100,h*y//100,w*a//100,h*b//100)


def scan(src, api, bounds, manual_clean):
    rows = []
    video = src.streams.video[0]
    duration = (src.duration or 0)//1000
    last, end = -1000, 0
    for frame in src.decode(video):
        end = round(1000*(frame.pts-(video.start_time or 0))*frame.time_base)
        if end-last < 240:
            continue
        last = end
        w,h = frame.width,frame.height
        x,y,a,b = region(bounds,w,h)
        if manual_clean:
            return [[0, 2**50, '', [(x,y,a,b)]]]
        image = frame.to_image().crop((x,y,a,b)).convert('L')
        scale = min(1.7,1280/image.width)
        image = image.resize((round(image.width*scale),round(image.height*scale)))
        api.SetImage(image.point(lambda p: 0 if p>178 else 255))
        lines, boxes = [], []
        api.Recognize()
        it=api.GetIterator()
        while it:
            box=it.BoundingBox(RIL.TEXTLINE)
            if box and it.Confidence(RIL.TEXTLINE)>33:
                left,top,right,bottom=(round(k/scale) for k in box)
                text=(it.GetUTF8Text(RIL.TEXTLINE) or '').strip()
                if len(text)>=2 and h*.01<bottom-top<h*.25:
                    lines.append(text)
                    boxes.append((max(0,x+left-5),max(0,y+top-4),min(w,x+right+5),min(h,y+bottom+4)))
            if not it.Next(RIL.TEXTLINE):
                break
        if lines:
            text='\n'.join(lines)
            if rows and end-rows[-1][1]<160 and SequenceMatcher(None,text,rows[-1][2]).ratio()>.83:
                rows[-1][1]=end+250
                if len(text)>len(rows[-1][2]): rows[-1][2]=text
            else:
                if rows: rows[-1][1]=min(rows[-1][1],end)
                rows.append([end,end+250,text,boxes])
        if duration: notify(end*40/duration)
    if rows and duration: rows[-1][1]=min(duration,rows[-1][1])
    return rows


class Repair:
    def __init__(self, path):
        from ai_edge_litert.interpreter import Interpreter
        self.net = Interpreter(model_path=str(path),num_threads=3)
        self.net.allocate_tensors()
        self.before = None

    def apply(self, image, boxes, ms):
        left,top,right,bottom=[f(v) for f,v in zip([min,min,max,max],zip(*boxes))]
        w,h=image.size
        # Work only on strips around captions. Retain the original pixels outside the masks.
        for x in range(left,right,420):
            bounds=(max(0,x-45),max(0,top-96),min(w,x+465),min(h,bottom+96))
            tile=image.crop(bounds)
            mask=Image.new("L",tile.size,0)
            for a,b,c,d in boxes:
                if max(a,x)<min(c,x+420):
                    mask.paste(255,(max(a,x)-bounds[0],b-bounds[1],min(c,x+420)-bounds[0],d-bounds[1]))
            size=max(tile.size)
            square=Image.new("RGB",(size,size))
            offset=(0,(size-tile.height)//2)
            square.paste(tile,offset)
            m=Image.new('L',square.size,0)
            m.paste(mask,offset)
            small=np.asarray(square.resize((512,512)),np.float32)/127.5-1
            keep=np.asarray(m.resize((512,512),Image.Resampling.NEAREST))<128
            data=np.empty((1,4,512,512),np.float32)
            data[0,0]=keep.astype(np.float32)-.5
            data[0,1:]=np.moveaxis(small*keep[:,:,None],2,0)
            if self.before is None or ms-self.time>200 or np.mean(abs(data-self.before))>.025 or not np.array_equal(data[0,0],self.before[0,0]):
                self.net.set_tensor(self.net.get_input_details()[0]['index'],data)
                self.net.invoke()
                out=self.net.get_tensor(self.net.get_output_details()[0]['index'])[0]
                self.patch=Image.fromarray(np.clip((np.moveaxis(out,0,2)+1)*127.5,0,255).astype('uint8'))
                self.before,self.time=data,ms
            patch=self.patch.resize(square.size).crop((0, offset[1],tile.width,offset[1]+tile.height))
            image.paste(patch,bounds,mask)


def render(path, rows, model, outfile):
    repair=Repair(model)
    with av.open(path, options={'protocol_whitelist':'file'}) as src, av.open(outfile,'w') as dst:
        video=src.streams.video[0]
        if video.width%2 or video.height%2: raise ValueError('H.264 · širina in višina morata biti sodi.')
        out=dst.add_stream('libx264', rate=video.average_rate or Fraction(25,1))
        out.width,out.height=video.width,video.height
        out.pix_fmt='yuv420p'
        out.codec_context.time_base=video.time_base
        if video.sample_aspect_ratio: out.codec_context.sample_aspect_ratio=video.sample_aspect_ratio
        out.options={'crf':'17','preset':'fast'}
        i=0
        for frame in src.decode(video):
            pts=frame.pts-(video.start_time or 0)
            ms=round(1000*pts*frame.time_base)
            while i<len(rows) and rows[i][1]<=ms: i+=1
            if i<len(rows) and rows[i][0]<=ms:
                image=frame.to_image()
                repair.apply(image,rows[i][3],ms)
                frame=av.VideoFrame.from_image(image)
            frame.pts=pts
            frame.time_base=video.time_base
            for packet in out.encode(frame): dst.mux(packet)
            if src.duration and ms%1000<45: notify(40+59*ms*1000/src.duration)
        for packet in out.encode(): dst.mux(packet)


if __name__ == '__main__':
    mode,film,assets,lang,bounds,output=sys.argv[1:]
    assets=Path(assets)
    os.chdir(assets)
    with av.open(film, options={'protocol_whitelist':'file'}) as src, PyTessBaseAPI(
            path='./ocr',lang=LANG[lang],psm=PSM.SINGLE_BLOCK if mode=='bitmap' else PSM.SPARSE_TEXT) as api:
        rows=bitmap(src,api) if mode=='bitmap' else scan(src,api,bounds,mode=='clean' and bounds!='auto')
    if not rows: raise ValueError('Ni zaznanih podnapisov. Preveri jezik in območje.')
    if mode=='clean': render(film,rows,Path('inpainting/migan.tflite'),output)
    else: Path(output).write_text(json.dumps([r[:3] for r in rows]),encoding='utf-8')
