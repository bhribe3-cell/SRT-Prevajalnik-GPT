        int w=width*9/10,h=0;
        java.awt.image.BufferedImage bitmap=null;
        if(!text.isEmpty()){
            var font=new java.awt.Font("SansSerif",java.awt.Font.BOLD,style.points*height/320);
            var frc=new java.awt.font.FontRenderContext(null,true,true);
            var lines=new ArrayList<java.awt.font.TextLayout>();
            for(String raw:text.split("<br>")){
                String line=CaptionText.plain(raw).strip();
                if(line.isEmpty())continue;
                var str=new java.text.AttributedString(line);
                str.addAttribute(java.awt.font.TextAttribute.FONT,font);
                var m=new java.awt.font.LineBreakMeasurer(str.getIterator(),frc);
                while(m.getPosition()<line.length()) lines.add(m.nextLayout(w-24));
            }
            int dy=font.getSize()*5/4;
            h=lines.size()*dy+16;
            if(h>=height) throw new IOException("Podnapis je prevelik za sliko.");
            bitmap=new java.awt.image.BufferedImage(w,h,java.awt.image.BufferedImage.TYPE_INT_ARGB);
            var g=bitmap.createGraphics();
            g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING,java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
            g.setStroke(new java.awt.BasicStroke(Math.max(3,dy/9),1,1));
            int baseline=8;
            for(var line:lines){
                var path=line.getOutline(java.awt.geom.AffineTransform.getTranslateInstance((w-line.getAdvance())/2,baseline+line.getAscent()));
                g.setColor(java.awt.Color.BLACK);g.draw(path);
                g.setColor(java.awt.Color.WHITE);g.fill(path);baseline+=dy;
            }
            g.dispose();
        }
