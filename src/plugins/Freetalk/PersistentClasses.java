/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import plugins.Freetalk.WoT.WoTIdentity;
import plugins.Freetalk.WoT.WoTMessage;
import plugins.Freetalk.WoT.WoTMessageList;
import plugins.Freetalk.WoT.WoTMessageRating;
import plugins.Freetalk.WoT.WoTMessageURI;
import plugins.Freetalk.WoT.WoTNewMessageListFetcher;
import plugins.Freetalk.WoT.WoTOwnIdentity;
import plugins.Freetalk.WoT.WoTOwnMessage;
import plugins.Freetalk.WoT.WoTOwnMessageList;
import plugins.Freetalk.tasks.NewBoardTask;
import plugins.Freetalk.tasks.OwnMessageTask;
import plugins.Freetalk.tasks.PersistentTask;
import plugins.Freetalk.tasks.SubscribeToAllBoardsTask;
import plugins.Freetalk.tasks.SubscribeToDefaultBoardsTask;
import plugins.Freetalk.tasks.WoT.IntroduceIdentityTask;

/** The classes of the objects which Freetalk stores in the database. */
final class PersistentClasses {

	/** All subclasses of {@link Persistent}, and Persistent itself. */
	static final List<Class<? extends Persistent>> CLASSES = Collections.unmodifiableList(Arrays.<Class<? extends Persistent>>asList(
		Persistent.class,
		Board.class,
		Board.DownloadedMessageLink.class,
		Configuration.class,
		FetchFailedMarker.class,
		IdentityStatistics.class,
		Message.class,
		Message.Attachment.class,
		MessageList.class,
		MessageList.MessageReference.class,
		MessageList.MessageFetchFailedMarker.class,
		MessageList.MessageListFetchFailedMarker.class,
		MessageRating.class,
		MessageURI.class,
		OutgoingAttachment.class,
		OwnMessage.class,
		OwnMessageList.class,
		OwnMessageList.OwnMessageReference.class,
		SubscribedBoard.class,
		SubscribedBoard.UnwantedMessageLink.class,
		SubscribedBoard.BoardMessageLink.class,
		SubscribedBoard.BoardThreadLink.class,
		SubscribedBoard.BoardReplyLink.class,
		PersistentTask.class,
		OwnMessageTask.class,
		IntroduceIdentityTask.class,
		NewBoardTask.class,
		SubscribeToAllBoardsTask.class,
		SubscribeToDefaultBoardsTask.class,
		WoTIdentity.class,
		WoTMessage.class,
		WoTMessageList.class,
		WoTMessageRating.class,
		WoTMessageURI.class,
		WoTNewMessageListFetcher.FetcherCommand.class,
		WoTNewMessageListFetcher.StartFetchCommand.class,
		WoTNewMessageListFetcher.AbortFetchCommand.class,
		WoTNewMessageListFetcher.UpdateEditionHintCommand.class,
		WoTOwnIdentity.class,
		WoTOwnMessage.class,
		WoTOwnMessageList.class));

	private PersistentClasses() { }

}
