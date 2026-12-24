import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;

/**
 * Makes the English copies of the two pictures of text the original ships
 * only in Chinese and Japanese:
 *
 *   prologue_en.png  ST_TEXT.V10 (the prologue scroll), written fresh
 *   ending_text_en.png  ED.V10 (the ending's scrolling text), written fresh
 *
 * Usage: java tools/MakeEnglishPictures.java <assets/img folder>
 * (HELP is written by the game itself: see MakeChinesePictures.java, help_plate.png)
 *
 * The English wording is a translation of the Japanese build's text.
 */
public class MakeEnglishPictures {
    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        File out = new File(args[0]);
        scroll(PROLOGUE, new File(out, "prologue_en.png"));
        scroll(ENDING, new File(out, "ending_text_en.png"));
    }

    private static final String[] PROLOGUE = {
        "You have passed the trial to join an order of knights,",
        "and are on the road home to tell your family.",
        "On the way, in a town, you hear a strange rumour:",
        "in a ruin in the wilds to the east,",
        "lights burn night after night.",
        "",
        "The townsfolk say:",
        "\"No one who passed the ruin's gate has come back.",
        "   Those lights belong to wandering dead.\"",
        "A traveller whispers:",
        "\"It is no ruin. A tower that rises at dusk,",
        "   a bell that rings, shadows that pass.",
        "   They only cannot be seen.\"",
        "A minstrel sings:",
        "\"Those who gather there are greedy;",
        "   what dwells there lies in wait;",
        "   even time only passes it by.\"",
        "A fortune-teller declares:",
        "\"Those who pass the gate bear a mark and walk with a squire.",
        "   Those who return bear a mark and walk with a squire.",
        "   Asleep in that land is the Elder Blaze,",
        "   an ancient flame that is not a god's.\"",
        "",
        "The gate rises black before you.",
        "You step forward, and the doors creak open.",
        "Lights and clamour, people coming and going, beckon you.",
        "You walk on with your strange squire",
        "to face a new trial.",
    };

    private static final String[] ENDING = {
        "Sure of it, you step onto the last magic circle,",
        "and light wraps around you.",
        "",
        "When you come to, you and your squire stand",
        "before the ruin's gate in the stillness of dusk,",
        "as if all of the adventure had been a dream.",
        "",
        "But you remember:",
        "the deadly fights with dangerous monsters,",
        "the people you met in the labyrinth,",
        "your squire fighting beside you through danger after danger,",
        "and above all, the Elder Blaze",
        "you won at the end of your search...",
        "",
        "You know",
        "that it was no dream.",
        "",
        "Minstrels sing, and all who gather here",
        "will listen with a full heart,",
        "to the tale of a nameless travelling adventurer and a squire",
        "who came to this land, and left it.",
        "",
        "And you take a step forward",
        "on the road to a further trial...",
    };

    private static void scroll(String[] lines0, File file) throws Exception {
        String[] PROLOGUE = lines0;
        int line = 28, top = 16, h = top + line * PROLOGUE.length + 16;
        BufferedImage img = new BufferedImage(640, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(new Font("Serif", Font.BOLD, 19));
        List<String> lines = new ArrayList<>(List.of(PROLOGUE));
        for (int i = 0; i < lines.size(); i++) {
            int y = top + line * (i + 1) - 8;
            g.setColor(new Color(0x2B, 0x2E, 0x6B));
            g.drawString(lines.get(i), 61, y + 1);
            g.setColor(new Color(0xDD, 0xDD, 0xDD));
            g.drawString(lines.get(i), 60, y);
        }
        g.dispose();
        ImageIO.write(img, "png", file);
    }
}
