package si.srtprevajalnik.gpt;

import java.nio.file.*;
import java.awt.image.BufferedImage;
import javax.swing.*;
import javax.imageio.ImageIO;
import static si.srtprevajalnik.gpt.Tools.*;

public class WindowChecks {
    static Studio window;
    static final Path ROOT=Path.of(System.getenv().getOrDefault("SRT_TEST_ROOT","."));
    public static void main(String[] args)throws Exception{
        System.setProperty("srt.data",Files.createTempDirectory("srt-check-").toString());
        Files.createDirectories(DATA);
        for(String lang:Studio.LANG)Ui.load(ASSETS,lang);Ui.load(ASSETS,"sl");
        if(WINDOWS){
            String sample=java.util.UUID.randomUUID().toString();
            Services.set(sample);
            if(!sample.equals(Services.key())||Files.readString(Services.KEY).contains(sample))throw new AssertionError();
            Services.set("");
        }
        if(!Services.newer("1.0.1")||Services.newer(Services.VERSION)||Services.newer("bad"))throw new AssertionError();
        SwingUtilities.invokeAndWait(()->{
            Studio.theme();window=new Studio(){
                @Override void error(Exception e){e.printStackTrace();message.setText(e.toString());}
            };window.setSize(1280,850);window.setVisible(true);
        });
        try{
            for(Task task:Task.values()){
                SwingUtilities.invokeAndWait(()->{
                    window.select(task.module);window.actions.setSelectedItem(task);
                    if(window.options("").task()!=task||!window.go.isShowing())throw new AssertionError();
                });
                SwingUtilities.invokeAndWait(()->{
                    if(task==Task.TRANSLATE||task==Task.BURN||task==Task.YT){
                        try{
                            var b=new BufferedImage(window.getContentPane().getWidth(),window.getContentPane().getHeight(),BufferedImage.TYPE_INT_RGB);
                            var g=b.createGraphics();window.getContentPane().printAll(g);g.dispose();
                            ImageIO.write(b,"png",ROOT.resolve("build/"+task.name()+".png").toFile());
                        }catch(Exception e){throw new AssertionError(e);}
                    }
                });
            }
            SwingUtilities.invokeAndWait(()->{
                window.select(0);window.actions.setSelectedItem(Task.CONVERT);
                window.folder=DATA;
                window.addFiles(java.util.List.of(ROOT.resolve("../app/src/androidTest/assets/studio.sup").toAbsolutePath()),false);
                window.go.doClick();
            });
            for(int i=0;i<120&&window.active!=null;i++)Thread.sleep(500);
            SwingUtilities.invokeAndWait(()->{
                if(window.saved.size()!=1||window.progress.getValue()!=100)throw new AssertionError(window.message.getText());
            });
            System.out.println("Desktop UI, key storage, navigation and conversion OK");
        }finally{SwingUtilities.invokeAndWait(()->window.dispose());}
    }
}
