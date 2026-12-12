package net.rimaki.rimakisb.gui.components;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.rimaki.rimakisb.voice.VoiceManager;

public final class VoiceStatusIndicator {
    public void render(GuiGraphicsExtractor g,int x,int y,int mouseX,int mouseY){
        String status=VoiceManager.getBackendStatus();
        String label=switch(status){case "connected"->"Connected";case "connecting"->"Connecting";case "disconnected"->"Disconnected";case "muted"->"Muted";default->"Not installed";};
        int color=switch(status){case "connected"->0xFF4ADE80;case "connecting","muted"->0xFFFBBF24;case "disconnected"->0xFFF87171;default->0xFF9A9A9A;};
        int width=96;
        g.fill(x,y,x+width,y+16,0xFF303030);g.outline(x,y,width,16,0xFF3F3F3F);g.fill(x+5,y+6,x+9,y+10,color);
        g.text(Minecraft.getInstance().font,label,x+13,y+4,0xFFE0E0E0);
        if(mouseX>=x&&mouseX<x+width&&mouseY>=y&&mouseY<y+16){
            String detail=switch(status){
                case "connected"->"Voice chat connected. Soundboard audio follows the selected voice mod's capture and send rules.";
                case "connecting"->"Waiting for the voice chat connection.";
                case "disconnected"->"Join a voice chat server to send soundboard audio.";
                case "muted"->"The voice chat currently reports the microphone as muted.";
                default->"Install Simple Voice Chat or Plasmo Voice to enable voice integration.";
            };
            int tw=Math.min(230,Minecraft.getInstance().font.width(detail)+12),tx=Math.min(Minecraft.getInstance().getWindow().getGuiScaledWidth()-tw-4,x),ty=y+20;
            g.fill(tx,ty,tx+tw,ty+24,0xF21E1E1E);g.outline(tx,ty,tw,24,0xFF3F3F3F);
            g.text(Minecraft.getInstance().font,Minecraft.getInstance().font.plainSubstrByWidth(detail,tw-10),tx+5,ty+8,0xFFE0E0E0);
        }
    }
}
