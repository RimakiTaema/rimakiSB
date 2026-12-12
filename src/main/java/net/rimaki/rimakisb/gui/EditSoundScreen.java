package net.rimaki.rimakisb.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.rimaki.rimakisb.sound.SoundEntry;
import net.rimaki.rimakisb.sound.SoundRegistry;
import net.rimaki.rimakisb.util.FileUtil;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

public final class EditSoundScreen extends Screen {
    private static final int PANEL = 0xF21E1E1E, BORDER = 0xFF333333, TEXT = 0xFFE0E0E0;
    private static final int PANEL_W = 260, PANEL_H = 110;
    private final Screen parent;
    private final SoundEntry entry;
    private EditBox name;
    // Same convention as the main screen: forced effective 3x scale; dialog keeps its design size, centered in the expanded frame.
    private float uiScale = 1f, offX, offY;
    private int availW = 480, availH = 270, panelX, panelY;
    private void layoutScale() {
        int guiScale = Math.max(1, Minecraft.getInstance().getWindow().getGuiScale());
        float forced = 3f / guiScale;
        uiScale = Math.max(0.5f, Math.min(forced, Math.min(width / 480f, height / 270f)));
        availW = Math.max(480, Math.round(width / uiScale));
        availH = Math.max(270, Math.round(height / uiScale));
        offX = (width - availW * uiScale) / 2f;
        offY = (height - availH * uiScale) / 2f;
        panelX = Math.max(0, (availW - PANEL_W) / 2);
        panelY = Math.max(0, (availH - PANEL_H) / 2);
    }
    private double designX(double x) { return (x - offX) / uiScale; }
    private double designY(double y) { return (y - offY) / uiScale; }
    private MouseButtonEvent designEvent(MouseButtonEvent e) { return new MouseButtonEvent(designX(e.x()), designY(e.y()), e.buttonInfo()); }
    public EditSoundScreen(Screen parent, SoundEntry entry) { super(Component.literal("Edit sound")); this.parent=parent;this.entry=entry; }
    @Override protected void init() {
        layoutScale();
        name=new EditBox(font,panelX+20,panelY+36,PANEL_W-40,20,Component.literal("Sound name"));name.setValue(entry.name);addRenderableWidget(name);
        addRenderableWidget(Button.builder(Component.literal("Save"),b->save()).bounds(panelX+20,panelY+68,104,20).build());
        addRenderableWidget(Button.builder(Component.literal("Cancel"),b->onClose()).bounds(panelX+PANEL_W-124,panelY+68,104,20).build());
    }
    private void save(){
        String value=name.getValue().trim(); if(value.isEmpty()){onClose();return;}
        try {
            String fileName=FileUtil.sanitizeFileName(value);
            String ext=entry.file.getFileName().toString(); int dot=ext.lastIndexOf('.'); if(dot>=0)ext=ext.substring(dot);
            Path requested=entry.file.getParent().resolve(fileName+ext);
            Path target=requested.equals(entry.file)?entry.file:FileUtil.resolveUnique(entry.file.getParent(),fileName+ext);
            if(!target.equals(entry.file))Files.move(entry.file,target,StandardCopyOption.REPLACE_EXISTING);
            Path oldMeta=entry.file.resolveSibling(entry.file.getFileName()+".json");
            if(!target.equals(entry.file)&&Files.exists(oldMeta))Files.move(oldMeta,target.resolveSibling(target.getFileName()+".json"),StandardCopyOption.REPLACE_EXISTING);
            SoundRegistry.reloadAsync();
        } catch(Exception e){net.rimaki.rimakisb.RimakiSB.LOGGER.warn("Could not rename sound {}",entry.file,e);}
        onClose();
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float pt){
        layoutScale();
        int dmx=(int)designX(mx),dmy=(int)designY(my);
        g.fill(0,0,width,height,0x99000000);
        g.pose().pushMatrix();g.pose().translate(offX,offY);g.pose().scale(uiScale,uiScale);
        g.fill(panelX,panelY,panelX+PANEL_W,panelY+PANEL_H,PANEL);g.outline(panelX,panelY,PANEL_W,PANEL_H,BORDER);
        super.extractRenderState(g,dmx,dmy,pt);
        g.centeredText(font,title,panelX+PANEL_W/2,panelY+12,TEXT);
        g.pose().popMatrix();
    }
    @Override public boolean mouseClicked(MouseButtonEvent e,boolean doubleClick){return super.mouseClicked(designEvent(e),doubleClick);}
    @Override public boolean mouseReleased(MouseButtonEvent e){return super.mouseReleased(designEvent(e));}
    @Override public void onClose(){Minecraft.getInstance().setScreenAndShow(parent);}
}
