package si.srtprevajalnik.gpt;

import com.formdev.flatlaf.*;
import javax.swing.*;
import javax.swing.border.*;
import java.awt.*;
import java.awt.event.*;
import java.nio.file.*;
import java.io.*;
import java.util.*;
import java.util.List;
import java.util.function.*;
import java.util.prefs.Preferences;
import static si.srtprevajalnik.gpt.Ui.t;
import static si.srtprevajalnik.gpt.Tools.*;

public class Studio extends JFrame {
    static final String[] MODULES={"Prevajanje in pretvorba podnapisov","Pretvorba videa v zvok ter zvoka v datoteko s podnapisi",
        "Pretvorba videa iz URL-povezave","Pretvorba videa YouTube","Video v zvok (samo govor)","Zapečenje in odstranjevanje podnapisov"};
    static final int[] TINT={0x09654e,0x1955a3,0x6641a3,0xa32640,0x984611,0x096878};
    static final Preferences prefs=Preferences.userNodeForPackage(Studio.class);
    static final String[] LANG={"sl","en","de","fr","es","it","bs"};
    final JPanel body=new JPanel(new BorderLayout(18,16)),forms=column(),settings=column(),rail=column();
    final JLabel heading=new JLabel(),message=new JLabel(" "),count=new JLabel();
    final JProgressBar progress=new JProgressBar();
    final JComboBox<Task> actions=new JComboBox<>();
    final JComboBox<Object> from=new JComboBox<>(),to=new JComboBox<>();
    final JComboBox<String> type=combo(Engine.TEXT),audio=combo(Engine.AUDIO),container=combo(List.of("MKV","MP4"));
    final JComboBox<String> quality=combo(List.of("CRF 17","CRF 20","CRF 25")),size=new JComboBox<>(),
        pixels=combo(List.of(t("Izvirna kakovost"),"4320p","2160p","1440p","1080p","720p","480p","360p")),
        voice=combo(List.of("onyx","nova","alloy","echo","shimmer","coral","sage")),
        font=new JComboBox<>(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()),
        position=combo(List.of(t("Spodaj"),t("Na sredini"),t("Zgoraj")));
    final JSpinner shift=new JSpinner(new SpinnerNumberModel(0,-3600000,3600000,100)),
        track=new JSpinner(new SpinnerNumberModel(1,1,100,1)),speed=new JSpinner(new SpinnerNumberModel(1.0,0.5,2.0,0.1)),
        border=new JSpinner(new SpinnerNumberModel(2,0,10,1));
    final JCheckBox translate=toggle("Prevedi pridobljene podnapise"),sync=toggle("Samodejno sinhroniziraj"),
        bold=toggle("Krepko"),box=toggle("Ozadje"),zip=toggle("Izvozi vse v ZIP");
    final JTextField url=new JTextField(),area=new JTextField("auto");
    final DefaultListModel<Path> files=new DefaultListModel<>();
    final JList<Path> list=new JList<>(files);
    final List<Path> subs=new ArrayList<>();
    final Map<Path,Path> pairs=new HashMap<>();
    final List<Path> saved=new ArrayList<>();
    final JButton go=button("Začni / nadaljuj",this::start),stop=button("Prekliči",this::cancel),color=button("Barva besedila",this::color);
    final JLabel folderLabel=new JLabel(),pairLabel=new JLabel();
    final JPanel footer=new JPanel(new BorderLayout(12,6));
    Path folder=Path.of(prefs.get("folder",System.getProperty("user.home")));
    String rgb="#FFFFFF";
    int module=-1;
    volatile Engine active;
    boolean switching;
    record Queue(List<Path> inputs,List<Path> subs,Map<Path,Path> pairs){}
    final Map<Integer,Queue> queues=new HashMap<>();
    int queueKey=-1;
    void switchQueue(Task a){
        int id=a.module==0&&a.pair()&&a!=Task.REFERENCE?6:a.module;
        if(id==queueKey)return;
        if(queueKey>=0)queues.put(queueKey,new Queue(Collections.list(files.elements()),List.copyOf(subs),Map.copyOf(pairs)));
        queueKey=id;
        files.clear();subs.clear();pairs.clear();
        var q=queues.get(id);
        if(q!=null){files.addAll(q.inputs());subs.addAll(q.subs());pairs.putAll(q.pairs());}
    }
    String pending="";
    int next;
    final List<Path> completed=new ArrayList<>();
    Path installer;

    Studio(){
        super("SRT Prevajalnik GPT   ·   "+Services.VERSION);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter(){public void windowClosing(WindowEvent e){
            if(active!=null){cancel();return;}
            dispose();
        }});
        var bounds=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setMinimumSize(new Dimension(Math.min(800,bounds.width),Math.min(570,bounds.height)));
        setSize(Math.min(1370,bounds.width),Math.min(900,bounds.height));setLocationRelativeTo(null);
        from.addItem(t("Samodejno zaznaj"));
        for(var l:TargetLanguage.values()){from.addItem(l);to.addItem(l);}
        for(var s:SubtitleStyle.values())size.addItem(t(s.label));
        font.setSelectedItem(WINDOWS?"Arial":"SansSerif");size.setSelectedIndex(prefs.getInt("size",1));
        quality.setSelectedIndex(1);translate.setSelected(true);
        var base=new JPanel(new BorderLayout(22,0));setContentPane(base);
        base.setBorder(new EmptyBorder(18,20,16,20));
        int width=getWidth()<1100?222:285;
        rail.setBorder(new EmptyBorder(0,0,0,6));
        addRow(rail,label("SRT   /   GPT",25));
        for(int i=0;i<6;i++){
            int idx=i;
            var b=button("",()->select(idx));
            b.setText("<html><div width='"+(width*2/3-14)+"'><b>0"+(i+1)+"</b>　"+t(MODULES[i])+"</div></html>");
            b.getAccessibleContext().setAccessibleName(t(MODULES[i]));
            b.setHorizontalAlignment(SwingConstants.LEADING);b.setBackground(new Color(TINT[i]));b.setForeground(Color.WHITE);
            b.setPreferredSize(new Dimension(width-22,Math.max(82,b.getPreferredSize().height+18)));
            addRow(rail,b);shortcut("F"+(i+1),()->select(idx));
        }
        addRow(rail,button("Nastavitve",this::preferences));
        var nav=scroll(rail);nav.setPreferredSize(new Dimension(width,1));base.add(nav,BorderLayout.WEST);
        base.add(body,BorderLayout.CENTER);
        heading.setFont(heading.getFont().deriveFont(Font.BOLD,23f));
        actions.addActionListener(e->{if(!switching)layoutTask();});
        list.setFixedCellHeight(50);list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new DefaultListCellRenderer(){
            public Component getListCellRendererComponent(JList<?> l,Object v,int i,boolean sel,boolean focus){
                Path p=(Path)v;
                Path linked=actions.getSelectedItem()!=null&&task().pair()?linked(p):null;
                var c=super.getListCellRendererComponent(l,(i+1)+"   "+p.getFileName()+(linked==null?"":"   ↔   "+linked.getFileName()),i,sel,focus);
                setToolTipText(p.toString());return c;
            }});
        list.addListSelectionListener(e->selection());
        list.getAccessibleContext().setAccessibleName(t("Datoteke"));
        progress.setStringPainted(true);progress.setPreferredSize(new Dimension(120,25));
        var bottom=column();addRow(bottom,message);addRow(bottom,progress);
        var buttons=new JPanel(new GridLayout(1,3,10,0));
        buttons.add(button("Odpri mapo",()->open(folder)));buttons.add(stop);buttons.add(go);
        stop.setEnabled(false);addRow(bottom,buttons);footer.add(bottom);body.add(footer,BorderLayout.SOUTH);
        shortcut("control O",()->choose(false));shortcut("control ENTER",this::start);
        shortcut("ESCAPE",this::cancel);shortcut("control COMMA",this::preferences);
        select(0);
    }
    void shortcut(String key,Runnable run){
        getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(key),key);
        getRootPane().getActionMap().put(key,new AbstractAction(){public void actionPerformed(ActionEvent e){run.run();}});
    }
    static JPanel column(){var panel=new JPanel();panel.setLayout(new BoxLayout(panel,BoxLayout.Y_AXIS));return panel;}
    static JScrollPane scroll(JComponent c){
        var s=new JScrollPane(c);s.setBorder(null);s.getVerticalScrollBar().setUnitIncrement(32);return s;
    }
    static JLabel label(String s,int size){
        var b=new JLabel(t(s));b.setFont(b.getFont().deriveFont(Font.BOLD,(float)size));return b;
    }
    static JCheckBox toggle(String text){return new JCheckBox(t(text));}
    static JComboBox<String> combo(List<String> labels){return new JComboBox<>(labels.toArray(String[]::new));}
    static JButton button(String name,Runnable action){
        var b=new JButton(t(name));b.addActionListener(e->action.run());return b;
    }
    static void addRow(JPanel panel,JComponent child){
        child.setAlignmentX(0);
        int height=child instanceof JProgressBar?25:Math.max(child instanceof JLabel?25:47,child.getPreferredSize().height);
        child.setMaximumSize(new Dimension(Integer.MAX_VALUE,height));child.setPreferredSize(new Dimension(100,height));
        panel.add(child);panel.add(Box.createVerticalStrut(9));
    }
    static void field(JPanel panel,String name,JComponent input){
        var l=label(name,15);l.setLabelFor(input);addRow(panel,l);addRow(panel,input);
    }
    void field(String name,JComponent c){field(settings,name,c);}
    void addButtons(JPanel panel,JButton... buttons){
        var line=new JPanel(new GridLayout(1,buttons.length,8,0));for(var b:buttons)line.add(b);addRow(panel,line);
    }
    void error(Exception e){notifyUser(t("Napaka"),t(Objects.toString(e.getMessage(),e.getClass().getSimpleName())));}
    void notifyUser(String title,String s){
        var area=new JTextArea(s,Math.min(12,Math.max(4,s.length()/50+2)),42);
        area.setEditable(false);area.setLineWrap(true);area.setWrapStyleWord(true);area.setCaretPosition(0);
        JOptionPane.showMessageDialog(this,new JScrollPane(area),title,JOptionPane.INFORMATION_MESSAGE);
    }
    void open(Path p){
        try{
            if(!Files.isDirectory(p)&&!Engine.ext(p).matches("srt|vtt|sup|ass|ssa|txt|idx|sub|sbv|sami|scc|stl|ttml|zip|mp4|mov|wmv|avi|mkv|webm|mpg|mpeg|m4v|ogg|mp3|wav|flac|aac|m4a|wma|ac3|opus"))
                throw new IOException("Neznana oblika videa.");
            Desktop.getDesktop().open(p.toFile());
        }catch(Exception e){error(e);}
    }
    Task task(){return (Task)actions.getSelectedItem();}
    void select(int idx){
        if(active!=null||idx==module)return;
        switching=true;module=idx;
        actions.removeAllItems();for(var a:Task.values())if(a.module==idx)actions.addItem(a);
        switching=false;layoutTask();
    }
    void layoutTask(){
        Task a=task();if(a==null)return;switchQueue(a);
        var top=column();
        heading.setText("<html><div width='"+Math.max(300,(int)((getWidth()-345)*.70))+"'>"+t(MODULES[module])+"</div></html>");heading.setForeground(prefs.getBoolean("dark",false)?Color.WHITE:new Color(TINT[module]));
        addRow(top,heading);field(top,"Opravilo",actions);
        var containerTop=((BorderLayout)body.getLayout()).getLayoutComponent(BorderLayout.NORTH);
        if(containerTop!=null)body.remove(containerTop);
        body.add(top,BorderLayout.NORTH);
        forms.removeAll();settings.removeAll();
        if(a.web()){
            field(forms,"HTTPS URL",url);
            if(a==Task.GET||a==Task.YT)field("Kakovost videa",pixels);
            addRow(forms,label("Samo dovoljeni prenosi brez DRM.",15));
        }else{
            addRow(forms,count);
            addRow(forms,button(a.module==0&&(!a.pair()||a==Task.REFERENCE)?"Dodaj podnapise":"Dodaj datoteke",()->choose(false)));
            addButtons(forms,button("Dodaj mapo",this::importFolder),button("Odpri iz oblaka",()->cloud(false)));
            var queue=scroll(list);queue.setPreferredSize(new Dimension(160,172));addRow(forms,queue);
            addButtons(forms,button("Odstrani datoteko",this::remove),button("Počisti seznam",this::reset));
            if(a.pair()){
                addRow(forms,button(a==Task.REFERENCE?"Referenčni podnapisi":"Dodaj podnapise",()->choose(true)));
                addRow(forms,pairLabel);
                addRow(forms,button("Poveži ročno",this::pair));
            }
            addButtons(forms,button("Predogled",this::preview),button("Uredi podnapise",this::edit));
        }
        addRow(forms,label("Shranjevanje",18));
        addRow(forms,folderLabel);
        addButtons(forms,button("Izberi mapo",()->pickFolder(folder)),button("Shrani v oblak",()->cloud(true)));
        if(!a.web())addRow(forms,zip);
        addRow(forms,button("Odpri rezultat",this::result));
        if(a.translate()||a.tts()||a.repair()||a==Task.WHISPER||a==Task.CONVERT||a==Task.BURN)field("Prevod iz",from);
        if(a.translate()||a.tts()){
            if(a.translate()&&a!=Task.TRANSLATE)addRow(settings,translate);
            field("Prevod v",to);
        }
        if(a==Task.OFFSET)field(a.label,shift);
        if(a==Task.EXTRACT)field("Številka sledi",track);
        if(a==Task.BURN)addRow(settings,sync);
        if(a.repair()||a==Task.OCR)field("Območje · auto / x1,y1,x2,y2 %",area);
        if(a.captions())field("Oblika podnapisov",type);
        if(a.video())field("Oblika videa",container);
        if(a.audio())field("Zvočni format",audio);
        if(a.tts()){field("Glas umetne inteligence",voice);field("Hitrost govora",speed);}
        if(a==Task.BURN)field("Kakovost videa",quality);
        if(a.captions()||a==Task.BURN){
            field("Velikost podnapisov",size);
            addRow(settings,label("ASS  /  "+t("Zapeči podnapise"),16));
            field("Pisava",font);addRow(settings,color);field("Položaj",position);field("Obroba",border);
            addRow(settings,bold);addRow(settings,box);
        }
        addRow(settings,button("AI API ključ (AI API Key)",this::preferences));
        Component old=((BorderLayout)body.getLayout()).getLayoutComponent(BorderLayout.CENTER);
        if(old!=null)body.remove(old);
        var split=new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,scroll(forms),scroll(settings));
        split.setResizeWeight(.61);split.setDividerSize(14);split.setBorder(null);split.setContinuousLayout(true);
        body.add(split,BorderLayout.CENTER);
        go.setBackground(new Color(TINT[module]));go.setForeground(Color.WHITE);
        count.setFont(count.getFont().deriveFont(Font.BOLD,17f));
        refresh();body.revalidate();body.repaint();
        SwingUtilities.invokeLater(()->split.setDividerLocation(.59));
    }
    void refresh(){
        count.setText(files.size()+" / 30    ·    25 GB");folderLabel.setText(folder.toString());folderLabel.setToolTipText(folder.toString());
        if(!files.isEmpty()&&list.getSelectedIndex()<0)list.setSelectedIndex(0);
        color.setIcon(new Swatch(Color.decode(rgb)));selection();list.repaint();
    }
    record Swatch(Color color) implements Icon{
        public int getIconHeight(){return 22;}public int getIconWidth(){return 22;}
        public void paintIcon(Component c,Graphics g,int x,int y){g.setColor(color);g.fillRect(x,y,21,21);g.setColor(Color.GRAY);g.drawRect(x,y,21,21);}
    }
    void selection(){
        var v=list.getSelectedValue();Path link=v==null?null:linked(v);
        pairLabel.setText(subs.size()+" / 30   ·   "+(link==null?"—":link.getFileName().toString()));
    }
    Path linked(Path p){
        if(pairs.containsKey(p))return pairs.get(p);
        if(files.size()>1&&subs.size()==1&&SyncEngine.match(p.getFileName().toString(),subs.getFirst().getFileName().toString())==0)return null;
        return Engine.match(p,subs);
    }
    void remove(){if(active==null&&list.getSelectedIndex()>=0){pairs.remove(list.getSelectedValue());files.remove(list.getSelectedIndex());refresh();}}
    void reset(){if(active==null){files.clear();pairs.clear();subs.clear();pending="";refresh();}}
    void pair(){
        var v=list.getSelectedValue();if(v==null||subs.isEmpty()){choose(true);return;}
        var p=(Path)JOptionPane.showInputDialog(this,v.getFileName(),t("Poveži ročno"),JOptionPane.PLAIN_MESSAGE,null,subs.toArray(),linked(v));
        if(p!=null){pairs.put(v,p);refresh();}
    }
    void color(){
        var c=JColorChooser.showDialog(this,t("Barva besedila"),Color.decode(rgb));
        if(c!=null){rgb=String.format("#%06X",c.getRGB()&0xffffff);refresh();}
    }
    void choose(boolean side){choose(side,Path.of(prefs.get("last",System.getProperty("user.home"))));}
    void choose(boolean side,Path base){
        if(active!=null||task().web())return;
        var fc=new JFileChooser(base.toFile());fc.setMultiSelectionEnabled(true);
        if(fc.showOpenDialog(this)!=JFileChooser.APPROVE_OPTION)return;
        prefs.put("last",fc.getCurrentDirectory().toString());
        addFiles(Arrays.stream(fc.getSelectedFiles()).map(File::toPath).toList(),side);
    }
    void addFiles(List<Path> selected,boolean side){
        try{
            var input=new LinkedHashSet<Path>();
            for(var p:selected){
                Tools.validate(p);
                if(side?!subs.contains(p):!files.contains(p))input.add(p);
            }
            Engine.count((side?subs.size():files.size())+input.size());
            if(side)subs.addAll(input);else files.addAll(input);
            refresh();
        }catch(Exception e){error(e);}
    }
    Path folderDialog(Path dir){
        var chooser=new JFileChooser(dir.toFile());chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        return chooser.showOpenDialog(this)==JFileChooser.APPROVE_OPTION?chooser.getSelectedFile().toPath():null;
    }
    void importFolder(){
        Path p=folderDialog(folder);if(p==null)return;
        String suffix=task().module==0&&(!task().pair()||task()==Task.REFERENCE)?"srt|vtt|ass|ssa|txt|xml|ttml|stl|idx|sbv|sup":
            "mkv|mp4|mov|avi|m4v|ts|wmv|webm|mpeg|mpg|mp3|wav|flac|ogg|m4a|opus|aac|wma|ac3";
        try(var stream=Files.list(p)){addFiles(stream.filter(Files::isRegularFile).filter(f->Engine.ext(f).matches(suffix)).sorted().limit(31).toList(),false);}
        catch(Exception e){error(e);}
    }
    void pickFolder(Path base){var p=folderDialog(base);if(p!=null){folder=p;prefs.put("folder",p.toString());refresh();}}
    void cloud(boolean save){
        var services=new String[]{"Google Drive","OneDrive","pCloud"};
        int n=JOptionPane.showOptionDialog(this,t("Izberi povezano mapo ali pogon."),t("Oblak"),JOptionPane.DEFAULT_OPTION,JOptionPane.QUESTION_MESSAGE,null,services,null);
        if(n<0)return;
        String key="cloud"+n;
        String home=System.getProperty("user.home");
        Path p=Path.of(prefs.get(key,switch(n){case 0->"G:\\";case 1->System.getenv().getOrDefault("OneDrive",home);default->"P:\\";}));
        // Never assume a drive letter identifies an authenticated provider.
        p=folderDialog(Files.isDirectory(p)?p:Path.of(home));
        if(p==null)return;
        prefs.put(key,p.toString());
        if(save){folder=p;prefs.put("folder",p.toString());refresh();}
        else choose(false,p);
    }
    void edit(){
        var file=list.getSelectedValue();if(file==null)return;
        if(task().pair()&&task()!=Task.REFERENCE)file=linked(file);
        if(file==null){choose(true);return;}
        try{
            if(Files.size(file)>8_000_000||!Engine.ext(file).matches("srt|vtt|ass|ssa|txt|ttml|xml|sbv"))
                throw new IOException("SRT, VTT, ASS, SSA, TXT, TTML, SBV · 8 MB");
            var editor=new JTextArea(SrtDocument.decode(Files.readAllBytes(file)),20,60);
            editor.setCaretPosition(0);
            if(JOptionPane.showConfirmDialog(this,scroll(editor),t("Uredi podnapise"),JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
            String value=editor.getText();CaptionText.decode(CaptionText.detect(file.toString(),value.getBytes(java.nio.charset.StandardCharsets.UTF_8)),value);
            Path dest=Files.createTempFile(folder,Engine.base(file)+"-edit-","."+Engine.ext(file));
            Files.writeString(dest,value);
            if(task().pair()&&task()!=Task.REFERENCE)pairs.put(list.getSelectedValue(),dest);
            else files.set(list.getSelectedIndex(),dest);
            refresh();message.setText(dest.toString());
        }catch(Exception e){error(e);}
    }
    void preview(){
        Path p=list.getSelectedValue();if(p==null)return;
        if(task().module==0&&!List.of(Task.SYNC,Task.WHISPER).contains(task())){edit();return;}
        Path side=linked(p);
        if(!task().pair()||side==null){open(p);return;}
        var options=options("");
        background(()->{
            var engine=new Engine(options,(s,n)->{});
            engine.dir=Files.createTempDirectory(DATA,"preview-");
            try{
                Files.writeString(engine.dir.resolve("preview.ass"),engine.style(engine.read(side).srt()));
                int code=new ProcessBuilder(Tools.exe("ffplay"),"-autoexit","-protocol_whitelist","file","-vf","ass=preview.ass",p.toString())
                    .directory(engine.dir.toFile()).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start().waitFor();
                if(code!=0)throw new IOException("FFplay");
            }finally{Tools.clear(engine.dir);}
        });
    }
    void result(){
        if(saved.isEmpty()){open(folder);return;}
        var p=(Path)JOptionPane.showInputDialog(this,t("Odpri rezultat"),"SRT",JOptionPane.PLAIN_MESSAGE,null,saved.toArray(),saved.getLast());
        if(p!=null)open(p);
    }
    Options options(String key){
        Task a=task();
        return new Options(a,folder,key,prefs.get("model",ApiUsage.DEFAULT),from.getSelectedIndex()==0?"auto":((TargetLanguage)from.getSelectedItem()).code,
            (TargetLanguage)to.getSelectedItem(),a==Task.TRANSLATE||a.tts()||a.translate()&&translate.isSelected(),
            (String)type.getSelectedItem(),(String)audio.getSelectedItem(),container.getSelectedIndex()==0?"mkv":"mp4",
            List.of(17,20,25).get(quality.getSelectedIndex()),SubtitleStyle.values()[size.getSelectedIndex()],(String)font.getSelectedItem(),
            rgb,List.of(2,5,8).get(position.getSelectedIndex()),(int)border.getValue(),bold.isSelected(),box.isSelected(),
            sync.isSelected(),(int)shift.getValue(),(String)voice.getSelectedItem(),(double)speed.getValue(),
            (a.repair()||a==Task.OCR)?area.getText().strip():"auto",List.of(0,4320,2160,1440,1080,720,480,360).get(pixels.getSelectedIndex()),(int)track.getValue()-1);
    }
    interface Job{void run()throws Exception;}
    void background(Job job){
        Thread.startVirtualThread(()->{try{job.run();}catch(Exception e){SwingUtilities.invokeLater(()->error(e));}});
    }
    void start(){
        if(active!=null)return;
        try{
            var a=task();
            var inputs=a.web()?List.of(url.getText().strip()):Collections.list(files.elements()).stream().map(Path::toString).toList();
            Engine.count(inputs.size());
            var sides=new ArrayList<Path>();
            for(var name:inputs){
                Path p=a.pair()?linked(Path.of(name)):null;
                if(a.pair()&&p==null)throw new IOException(name+"\n"+t("Najprej poveži video in podnapise."));
                if(p!=null&&sides.contains(p)&&!pairs.containsKey(Path.of(name)))throw new IOException(t("Poveži ročno")+"\n"+name);
                sides.add(p);
            }
            var empty=options("");
            var o=empty.billable()?options(Services.key()):empty;
            if(o.billable()){
                if(o.key().isBlank()){preferences();return;}
                String estimate="";
                if(a==Task.TRANSLATE&&inputs.stream().noneMatch(f->f.toLowerCase(Locale.ROOT).matches(".*[.](idx|sup|sub)"))){
                    long bytes=0;
                    for(var p:inputs)bytes+=Files.size(Path.of(p));
                    estimate="\n"+t("Ocena")+" · "+ApiUsage.forecast(o.model(),bytes,inputs.size());
                }
                if(JOptionPane.showConfirmDialog(this,t("OpenAI API se obračuna posebej.")+estimate+"\n"+o.model()+"  ·  "+inputs.size()+"\n"+t("Zvok ali besedilo bo poslano OpenAI."),
                    "OpenAI",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
            }
            if(a.web()&&inputs.getFirst().isBlank())throw new IOException("HTTPS URL");
            boolean archive=!a.web()&&zip.isSelected();
            prefs.putInt("size",size.getSelectedIndex());
            String id=hash(inputs.toString()+sides+empty.hashCode()+archive);
            if(!pending.equals(id)){next=0;pending=id;completed.clear();}
            int[] index={next};
            progress.setValue(0);
            var worker=new Engine(o,(phase,n)->{
                int i=index[0];
                SwingUtilities.invokeLater(()->{
                    progress.setValue(n);
                    progress.setString(t(phase)+" · "+n+" %     /     "+t("Skupaj")+" · "+i+" / "+inputs.size());
                    message.setText(a.web()?t(a.label):Path.of(inputs.get(Math.min(i,inputs.size()-1))).getFileName().toString());
                });
            });
            active=worker;
            worker.outputs.addAll(completed);
            setIdle(false);
            Thread.startVirtualThread(()->{
                Exception failure=null;
                try{
                    for(int i=next;i<inputs.size();i++){
                        index[0]=i;worker.check();
                        worker.run(inputs.get(i),sides.get(i));
                        next=i+1;completed.clear();completed.addAll(worker.outputs);
                    }
                    if(archive)worker.zip();
                }catch(Exception ex){failure=ex;}
                final Exception issue=failure;
                SwingUtilities.invokeLater(()->{
                    saved.clear();saved.addAll(worker.outputs);
                    active=null;setIdle(true);
                    if(issue==null){pending="";next=0;completed.clear();progress.setString(null);progress.setValue(100);message.setText(t("Končano")+" · "+saved.size()+worker.usage.summary());}
                    else{
                        message.setText(t(worker.stopped?"Ustavljeno":"Napaka")+" · "+next+"/"+inputs.size()+worker.usage.summary());
                        if(!worker.stopped)error(issue);
                    }
                    if(installer!=null)install();
                });
            });
        }catch(Exception e){error(e);}
    }
    void setIdle(boolean on){
        setEnabledTree(body,on);setEnabledTree(rail,on);stop.setEnabled(!on);go.setEnabled(on);
        message.setEnabled(true);progress.setEnabled(true);
    }
    static void setEnabledTree(Component c,boolean on){
        c.setEnabled(on);if(c instanceof Container box)for(var child:box.getComponents())setEnabledTree(child,on);
    }
    void cancel(){
        var worker=active;
        if(worker!=null){stop.setEnabled(false);Thread.startVirtualThread(worker::stop);}
    }
    void preferences(){
        if(active!=null)return;
        var options=column();
        var key=new JPasswordField(30);
        try{key.setText(Services.key());}catch(Exception e){error(e);}
        field(options,"AI API ključ (AI API Key)",key);
        var reveal=toggle("Prikaži ključ");char mask=key.getEchoChar();reveal.addActionListener(e->key.setEchoChar(reveal.isSelected()?(char)0:mask));addRow(options,reveal);
        JComboBox<String> models=combo(List.of(ApiUsage.DEFAULT,"gpt-4.1","gpt-4o-mini","gpt-4o"));
        models.setEditable(true);models.setSelectedItem(prefs.get("model",ApiUsage.DEFAULT));field(options,"Model",models);
        addButtons(options,button("Preveri ključ in povezavo",()->{
            var k=new String(key.getPassword()).strip();
            background(()->{
                var result=Services.models(k);
                SwingUtilities.invokeLater(()->{
                    var selected=models.getSelectedItem();
                    models.removeAllItems();result.forEach(models::addItem);
                    if(result.contains(selected))models.setSelectedItem(selected);
                    JOptionPane.showMessageDialog(options,"OpenAI · "+result.size()+" "+t("Model"));
                });
            });
        }),button("Izbriši ključ",()->key.setText("")));
        var language=combo(List.of("Slovenščina","English","Deutsch","Français","Español","Italiano","Bosanski"));
        language.setSelectedIndex(Arrays.asList(LANG).indexOf(prefs.get("lang","sl")));
        field(options,"Jezik aplikacije",language);
        var languageCaption=(JLabel)options.getComponent(options.getComponentCount()-4);
        languageCaption.setText(t("Jezik aplikacije")+" (Language)");
        var dark=toggle("Temni način");dark.setSelected(prefs.getBoolean("dark",false));addRow(options,dark);
        var dwell=toggle("Klik z zadržanjem kazalca (1,5 s)");dwell.setSelected(prefs.getBoolean("dwell",false));addRow(options,dwell);
        var auto=toggle("Samodejne posodobitve");auto.setSelected(prefs.getBoolean("updates",true));addRow(options,auto);
        addButtons(options,button("Preveri posodobitve",()->updates(true)),button("Počisti predpomnilnik",()->{
            if(JOptionPane.showConfirmDialog(options,t("Odstranim tudi shranjene popravke?"),"SRT",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION)
                try{Tools.clear(DATA.resolve("cache"));}catch(Exception e){error(e);}
        }));
        var view=scroll(options);view.setPreferredSize(new Dimension(560,Math.min(getHeight()-170,700)));
        if(JOptionPane.showConfirmDialog(this,view,t("Nastavitve"),JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE)!=JOptionPane.OK_OPTION)return;
        try{
            String model=models.getEditor().getItem().toString().strip();
            if(!ApiUsage.supported(model))throw new IOException("Model · "+model);
            var k=new String(key.getPassword()).strip();
            Services.set(k);
            prefs.put("model",model);prefs.putBoolean("dwell",dwell.isSelected());prefs.putBoolean("updates",auto.isSelected());
            String lang=LANG[language.getSelectedIndex()];
            boolean restart=!lang.equals(prefs.get("lang","sl"));
            prefs.put("lang",lang);prefs.putBoolean("dark",dark.isSelected());
            theme();SwingUtilities.updateComponentTreeUI(this);
            if(restart)JOptionPane.showMessageDialog(this,t("Znova zaženi aplikacijo."));
        }catch(Exception e){error(e);}
    }
    void updates(boolean manual){
        if(!WINDOWS)return;
        Thread.startVirtualThread(()->{
            try{
                var update=Services.update();
                SwingUtilities.invokeLater(()->{
                    if(update==null){if(manual)JOptionPane.showMessageDialog(this,t("Aplikacija je posodobljena."));return;}
                    installer=update;
                    if(active==null)install();
                });
            }catch(Exception e){if(manual)SwingUtilities.invokeLater(()->error(e));}
        });
    }
    void install(){
        if(JOptionPane.showConfirmDialog(this,t("Namesti posodobitev?"),"SRT",JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION)
            try{new ProcessBuilder(installer.toString(),"/SILENT","/NORESTART","/restartapp=1").start();System.exit(0);}
            catch(IOException e){error(e);}
        else {installer.toFile().delete();installer=null;}
    }
    static void theme(){
        if(prefs.getBoolean("dark",false))FlatDarkLaf.setup();else FlatLightLaf.setup();
        UIManager.put("defaultFont",new Font("Dialog",Font.PLAIN,16));
        UIManager.put("Button.arc",14);UIManager.put("Component.arc",10);
        UIManager.put("Component.focusWidth",3);UIManager.put("ScrollBar.width",19);
        UIManager.put("Component.minimumWidth",70);UIManager.put("Button.minimumHeight",42);
    }
    static void gaze(){
        // Pointer devices, including eye trackers in mouse mode. One activation per entry.
        Toolkit.getDefaultToolkit().addAWTEventListener(event->{
            if(!(event instanceof MouseEvent e)||!(e.getComponent() instanceof AbstractButton b))return;
            if(e.getID()==MouseEvent.MOUSE_EXITED||e.getID()==MouseEvent.MOUSE_PRESSED){
                if(b.getClientProperty("dwell") instanceof javax.swing.Timer timer)timer.stop();
            }else if(e.getID()==MouseEvent.MOUSE_ENTERED&&prefs.getBoolean("dwell",false)&&b.isEnabled()
                &&SwingUtilities.getWindowAncestor(b) instanceof Studio&&!(b instanceof javax.swing.plaf.basic.BasicArrowButton)){
                var timer=new javax.swing.Timer(1500,x->{
                    if(b.isShowing()&&b.isEnabled()&&b.getMousePosition()!=null&&SwingUtilities.getWindowAncestor(b).isActive())b.doClick();
                });
                timer.setRepeats(false);b.putClientProperty("dwell",timer);timer.start();
            }
        },AWTEvent.MOUSE_EVENT_MASK);
    }
    public static void main(String[] args)throws Exception{
        Files.createDirectories(DATA);Ui.load(ASSETS,prefs.get("lang","sl"));
        SwingUtilities.invokeLater(()->{
            theme();gaze();
            var window=new Studio();window.setVisible(true);
            if(prefs.getBoolean("updates",true))window.updates(false);
        });
    }
}
