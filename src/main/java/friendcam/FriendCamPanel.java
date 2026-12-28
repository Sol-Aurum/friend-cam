package friendcam;

import java.awt.BorderLayout;
import java.awt.GridLayout;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import friendcam.viewer.Room;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.PluginPanel;

/** The side panel: the group, who is in it, and whose camera is open. Swing thread only. */
final class FriendCamPanel extends PluginPanel
{
	private final FriendCamPlugin plugin;
	private final FriendCamConfig config;
	private final JLabel status = new JLabel();
	private final JCheckBox share = new JCheckBox("Camera"), stats = new JCheckBox("Stats"),
		inventory = new JCheckBox("Inventory"), equipment = new JCheckBox("Equipment");
	private final JPanel sharing = column();
	private final JLabel watchedBy = new JLabel();
	private final JPanel members = column();
	private String shown;
	private final JButton create = new JButton("Create group"), join = new JButton("Enter invite");
	private final JButton copy = new JButton("Copy invite"), id = new JButton("Copy group ID"),
		leave = new JButton("Leave group");

	FriendCamPanel(FriendCamPlugin plugin, FriendCamConfig config)
	{
		this.plugin = plugin;
		this.config = config;
		setLayout(new BorderLayout());
		JPanel all = column();
		share.setToolTipText("Everyone in your group can watch you while this is on.");
		share.addActionListener(e -> share());
		stats.setToolTipText("Hitpoints, prayer, run energy and special attack.");
		stats.addActionListener(e -> config.setShareStats(stats.isSelected()));
		inventory.setToolTipText("What you carry. Never your bank.");
		inventory.addActionListener(e -> config.setShareInventory(inventory.isSelected()));
		equipment.setToolTipText("The exact items you wear. How you look is always part of the picture.");
		equipment.addActionListener(e -> config.setShareEquipment(equipment.isSelected()));
		sharing.add(new JLabel("Sharing Options:"));
		for (JCheckBox box : new JCheckBox[]{share, stats, inventory, equipment})
		{
			sharing.add(box);
		}
		create.addActionListener(e -> create());
		join.addActionListener(e -> join());
		copy.setToolTipText("The relay address and your join code. Anyone who has it can join.");
		copy.addActionListener(e -> copy(GroupKey.invite(config.relay(), config.joinCode())));
		id.setToolTipText("For whoever runs the relay. It lets the relay serve your group, not see into it.");
		id.addActionListener(e -> copy(new GroupKey(config.joinCode()).address));
		leave.addActionListener(e ->
		{
			if (JOptionPane.showConfirmDialog(this, "Leave this group? You need an invite to come back.", "Friend Cam",
				JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION)
			{
				config.setJoinCode("");
			}
		});
		JPanel buttons = new JPanel(new GridLayout(0, 1, 0, 6));
		buttons.setOpaque(false);
		for (JButton b : new JButton[]{create, join, copy, id, leave})
		{
			buttons.add(b);
		}
		JLabel credits = new JLabel();
		wide(credits, "Capture and 3D view based on 3D Replay Recorder by Zoinkwiz.");
		credits.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		for (JComponent c : new JComponent[]{status, sharing, watchedBy, members, buttons, credits})
		{
			c.setAlignmentX(LEFT_ALIGNMENT);
			all.add(c);
			all.add(Box.createVerticalStrut(10));
		}
		add(all, BorderLayout.NORTH);
	}

	private static JPanel column()
	{
		JPanel panel = new JPanel();
		panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
		panel.setOpaque(false);
		return panel;
	}

	private void share()
	{
		boolean on = share.isSelected();
		if (on && JOptionPane.showConfirmDialog(this,
			"Everyone with your group's join code will be able to watch you play.\n"
				+ "It goes through your group's relay, a 3rd-party server not controlled or verified by the RuneLite developers.\n"
				+ "The relay sees your IP address. Your name and scene data are encrypted.",
			"Share my camera?",
			JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION)
		{
			share.setSelected(false);
			return;
		}
		config.setShare(on);
	}

	private static void copy(String text)
	{
		Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
	}

	private void create()
	{
		if (config.relay().trim().isEmpty())
		{
			String relay = JOptionPane.showInputDialog(this,
				"Address of your relay, for example https://relay.example.com:", "Friend Cam",
				JOptionPane.PLAIN_MESSAGE);
			if (relay == null)
			{
				return;
			}
			if (!relay.trim().matches("https?://\\S+"))
			{
				JOptionPane.showMessageDialog(this, "The address has to start with http:// or https://.");
				return;
			}
			config.setRelay(relay.trim());
		}
		config.setJoinCode(GroupKey.create());
	}

	private void join()
	{
		String text = JOptionPane.showInputDialog(this, "Invite from your friend:", "Friend Cam",
			JOptionPane.PLAIN_MESSAGE);
		if (text == null)
		{
			return;
		}
		String[] invite = GroupKey.readInvite(text);
		if (invite == null)
		{
			JOptionPane.showMessageDialog(this,
				"That invite is not complete. It is a web address followed by a join code.");
			return;
		}
		if (JOptionPane.showConfirmDialog(this, "This group uses the relay at " + invite[0]
			+ ".\nThat is a 3rd-party server not controlled or verified by the RuneLite developers. It will see your IP address.",
			"Join this group?", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION)
		{
			return;
		}
		config.setRelay(invite[0]);
		config.setJoinCode(invite[1]);
	}

	void update(FriendCamPlugin.View view)
	{
		StringBuilder now = new StringBuilder().append(config.share()).append(config.shareStats())
			.append(config.shareInventory()).append(config.shareEquipment()).append(plugin.together())
			.append(config.joinCode()).append('\n').append(config.relay())
			.append('\n').append(view.status).append(view.joined).append(view.watching).append(view.watchedBy);
		for (Relay.Member m : view.members)
		{
			now.append('\n').append(m.id).append(m.card.name).append(m.card.sharing).append(m.card.note);
		}
		// Replacing a button under the mouse loses the click.
		if (now.toString().equals(shown))
		{
			return;
		}
		shown = now.toString();
		boolean grouped = !config.joinCode().isEmpty();
		wide(status, view.status);
		share.setSelected(config.share());
		stats.setSelected(config.share() && config.shareStats());
		inventory.setSelected(config.share() && config.shareInventory());
		equipment.setSelected(config.share() && config.shareEquipment());
		for (JCheckBox box : new JCheckBox[]{stats, inventory, equipment})
		{
			box.setEnabled(config.share());
		}
		sharing.setVisible(grouped);
		wide(watchedBy, view.watchedBy.isEmpty() ? "" : "Watching you: " + String.join(", ", view.watchedBy));
		create.setVisible(!grouped);
		join.setVisible(!grouped);
		copy.setVisible(grouped && !config.relay().trim().isEmpty());
		id.setVisible(GroupKey.valid(config.joinCode()));
		leave.setVisible(grouped);
		members.removeAll();
		if (view.joined && view.status.isEmpty() && view.members.isEmpty())
		{
			JLabel empty = new JLabel();
			wide(empty, "Nobody else is here yet. Send a friend the invite.");
			members.add(empty);
		}
		for (Relay.Member member : view.members)
		{
			boolean open = view.watching.contains(member.id), beside = !view.watching.isEmpty() && plugin.together(),
				full = beside && view.watching.size() >= Room.MOST;
			JPanel row = new JPanel(new BorderLayout(6, 0));
			row.setAlignmentX(LEFT_ALIGNMENT);
			row.setBackground(ColorScheme.DARKER_GRAY_COLOR);
			row.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
			String note = member.card.note == null ? "" : member.card.note;
			JLabel label = new JLabel();
			text(label, member.card.name + (!member.card.sharing ? "\nnot sharing"
				: note.isEmpty() ? "" : note.equals(Relay.Card.LOGGED_OUT) ? "\n" + note : "\npaused " + note));
			row.add(label, BorderLayout.CENTER);
			JButton watch = new JButton(open ? "Close" : beside ? "Add" : "Watch");
			if (!open && full)
			{
				watch.setToolTipText(Room.MOST + " cameras is the most");
			}
			watch.setEnabled(open || member.card.sharing && !full);
			watch.addActionListener(e ->
			{
				if (open)
				{
					plugin.stopWatching(member.id);
				}
				else
				{
					plugin.watch(member);
				}
			});
			row.add(watch, BorderLayout.EAST);
			members.add(row);
			members.add(Box.createVerticalStrut(4));
		}
		revalidate();
		repaint();
	}

	/** Fills the panel's width. Without a fixed width, Swing reserves too few lines for text that wraps. */
	private static void wide(JLabel label, String text)
	{
		text(label, text);
		label.setText(
			label.getText().replaceFirst("<html>", "<html><body width=" + (PANEL_WIDTH - 2 * BORDER_OFFSET) + ">"));
	}

	/** Wraps, and escapes: some of it comes from other clients. */
	private static void text(JLabel label, String text)
	{
		label.setVisible(!text.isEmpty());
		label.setText("<html>" + text.replace("&", "&amp;").replace("<", "&lt;").replace("\n", "<br>") + "</html>");
	}
}
