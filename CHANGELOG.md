# Changelog

Versions of this fork (dagga/plugin-Freetalk). The previous version is the official build0013.

## 0.6 (version 30)

Search in the messages (#238), and files which are attached to messages (#239).

**To update from 0.5, 0.4.1 or 0.4 there is nothing to do. To update from 0.3 or older, start 0.4.1 once before.**

### Search

- **New page "Search"** in the menu: It finds messages of your subscribed boards by their text, subject, author, board and date (#238). There
  is also a field for it above the list of the boards and above the threads of a board.
- Several words must all be in the message. `"two words"` finds them side by side, `-word` excludes a word, and `OR` finds one or the
  other. The page explains it with examples. Accents and all alphabets work, upper and lower case are the same.
- **All messages of an identity**, threads and replies: Click on the number of messages beside its name.
- Searching does not mark a message as read, and nothing about it is sent to the network.

### Attached files

- **The forms for a new thread and a reply can attach files:** up to 10 per message, 32 MiB each and 64 MiB together. Freetalk inserts
  them into Freenet, and sends the message after that. The outbox shows how many files are inserted, why one failed, and the text of the
  message. It continues after a restart of the node.
- Files which are in Freenet already can be attached by their CHK or SSK key.
- **Freetalk removes the metadata of JPEG, PNG and WebP pictures**, such as position, date and camera, without changing the picture. You
  can switch this off for each file.
- **Below a message there is a block "Attachments"** with the name, type and size of each file. It is closed at first. Pictures are shown
  small in it if you allowed pictures in the settings.
- Files are opened and downloaded through the content filter of the node. Below the list you can switch the filter off for a download, for
  example for an archive, which the filter always refuses.
- A paper clip with the number of files is shown in the list of the threads and in the tree of a thread.
- Newsreaders show the names and keys of the files below the text.
- A message with a strange attachment, for example of an unknown type, was never shown. Now its text is.

### Network

- The messages of a new message list are fetched at once, not at the next check 2.5 to 7.5 minutes later (#237).

### Web interface

- The forms for a new thread and a reply look like the page of a thread, and the text field is as wide as the message.
- **Links and pictures in a message can no longer lead to other pages of your node.** A message could log out everybody who opened its
  thread and had allowed pictures (#250).
- At most 5 different pictures in the texts are loaded per page, the others are links. Many pictures which do not exist could block all
  pages of the node in the browser.

### Compatibility

- The database of 0.5 is used as it is, with a new table for the files. 0.5 can still open it after that. **Before you go back, wait until
  no message in the outbox waits for its files:** An older version sends it without them.
- New directory `Freetalk/attachments`: It contains the files until they are inserted.
- The format of the messages on the network does not change. The keys of the files are also added at the end of the text, so users of 0.3
  to 0.5 see them there as links.
- Java 11 or later, as with 0.4.
- Freetalk needs WebOfTrust. The official build0021 is enough. The unofficial build0023 ("BetterWoT") is recommended, because it is much
  faster, but not required. If you use it on Windows, take the file `WebOfTrust-build0023-rc3.jar`: The two files which were published
  before cannot open their database there.

### Tested

- Unit tests: 834 (CI on Linux and Windows, Java 11 to 25), 230 more than with 0.5.
- On an empty node on Windows and on Linux: first start, new identity, message and restart, on Windows also the daily copy of the database.
  On Linux with WebOfTrust build0021 and build0023, on Windows with build0023.
- On a test node, an update from 0.5 and the way back to 0.5: The identity, its board and its unsent messages are kept.
- On a node in real use with fred 1507: messages with several pictures, and the search.
- Search in 50,000 messages of a generated database, with 512 MB of memory for Java.

### Known limitations

- A file which is in Freenet cannot be deleted, neither by you nor by anybody else.
- Inserting files takes minutes to hours, and the message waits for all of them.
- The names of the files are published. Characters which Freenet cannot have in an address, such as emojis, become `_`.
- The metadata of other files are not removed, for example of HEIC pictures, videos, PDF and office documents.
- The node removes the orientation of a photo when it is opened, so it can be shown lying. It refuses lossless WebP pictures.
- While many pictures are loading, the browser may have no connection left for other pages of the node.
- To search for the word "or", write it in quotes.
- Messages of an author whom you begin to distrust can still be found for up to a day.
- If the node is killed while Freetalk stores much data at once, a part of it can be missing (#235, a bug of H2).
- Introduction puzzles were never tested (#79).
- The other known limitations of 0.5 remain. The one about db4o in WebOfTrust does not concern its build0023.

## 0.5 (version 29)

Losing the database does no permanent damage anymore: Freetalk keeps verified copies of it, and repairs it at startup (#81). The old
database engine db4o is gone (#208).

**To update from 0.3 or older, start 0.4.1 once before.** To update from 0.4 or 0.4.1 there is nothing to do.

### Database

- **Freetalk keeps two copies of its database** in the directory `Freetalk/copies` of the node, and makes a new one once per day. It opens
  each new copy and reads all of it before it deletes the oldest one (#81).
- **Freetalk writes what it cannot download again to the small file `Freetalk/Freetalk-user-data.txt`**: your subscriptions, settings,
  ratings and the messages which were not sent yet (#81). It contains no private keys, but it tells which identities are yours.
- **If the database is damaged or missing when Freetalk starts, Freetalk replaces it** by its newest good copy, or by an empty one if there
  is none. It restores the rest from the user data file, and downloads the messages again (#81). The page of the alerts of the node tells
  about it. The damaged file is renamed, never deleted.
- Freetalk does not copy the old database `Freetalk.db4o` of 0.3 anymore. If it finds only this file, it does not start with an empty
  database, but shows a page which tells how to keep your data. There you can also choose to start without the old data (#208).
- Freetalk never changes or deletes `Freetalk.db4o`. Once you use 0.4 or later it is not needed anymore: You can delete it.
- `Freetalk.jar` has 3.5 MB instead of 4.8 MB, because it does not contain db4o anymore (#208).

`Freetalk.db4o`, `Freetalk.mv.db`, its copies and a damaged database contain the private keys of your identities. To remove all data of
Freetalk, delete the whole directory `Freetalk`.

### Network

- On a slow node, the message lists of an author who neither posted in the last 30 days nor published the index in WoT arrived one
  per 12 hours. Now the following lists are fetched as soon as one was found, up to 32 at a time (#219).

### Web interface

- A dot to the right of "Forums" in the menu of the node shows that there are unread messages in your boards.
- The search and the filters of the boards and of the identities are in one line if the page is wide enough.
- The statistics page has its numbers as Markdown, to copy them into a message.
- A long subject does not make the rows of the board list higher anymore: Its column is wider, and it is cut if it is still too long.
- When the node starts, Freetalk does not wait for WebOfTrust anymore before it starts itself. Its pages are available earlier, and it
  connects to WebOfTrust as soon as that is ready.

### Compatibility

- The database of 0.4 is used as it is. 0.4.1 can still open it after that.
- Java 11 or later, as with 0.4.
- The messages and message lists on the network, FCP and NNTP do not change.

### Tested

- Unit tests: 604 (CI on Linux and Windows, Java 11 to 25). There are fewer than with 0.4.1 because those which ran everything a second
  time with db4o are gone.
- 12,000 files with random damage: Freetalk could always start, and never had less than its copy. 168 times it was killed while it wrote:
  the database was never called damaged after that.
- On demo nodes with fred 1507: a damaged database with a copy, a lost one without a copy, and the page which is shown if there is only
  a (dummy) database of 0.3.
- On a demo node, an update from 0.4.1: all messages, boards and lists are kept. 0.4.1 also opened the database after 0.5 had used it.
- With a database of a node in real use, 13 MB: The check at startup takes 0.1 s, 0.5 s the first time, and a copy 0.4 s.

### Known limitations

- The first copy is made 10 minutes after the first start.
- Damage inside of a text which can still be read is not noticed.
- After a repair, messages which were read since the last copy can be shown as unread, and boards which every new identity gets at first are
  subscribed again.
- To go back to an older backup by hand, replace the whole directory `Freetalk`, not only `Freetalk.mv.db`: Otherwise Freetalk notices that
  the content is old, and uses its newer copy.
- The known limitations of 0.4 remain.

## 0.4.1 (version 28)

For users who receive no messages, probably because their node is slow: Freetalk fetches the message lists of the authors
directly (#215, #216).

### Fixes

- **Some users received no messages at all.** Freetalk looked for the message lists of an author with a search which only told its
  result at its end, once the next lists were not found either. That took minutes on a good node, and on a slow one longer than the
  15 minutes after which it was cancelled, each time. Now the list which the author published in WoT, or the next one, is also
  fetched directly, which takes seconds.
- The list which an author published in WoT is looked for again after 30 minutes if it was not found, then after increasing delays,
  instead of after 12 hours, and before those of the thousands of identities which never wrote.

### Compatibility

- The database does not change. To update from 0.3 or older to 0.5, start 0.4 or 0.4.1 once before (#208).
- The messages and message lists on the network, FCP and NNTP do not change.

### Tested

- Unit tests: 795 (CI on Linux and Windows, Java 11 to 25), 3 of them new.
- On isolated test nodes with a search which never ends: a new reader with 0.4 received no message list, a new reader
  with this change received the one which the author had published as soon as its check started.
- On a node in real use the published lists of 7 authors were fetched directly in 2 to 25 s. The search took 5 to 8
  minutes.
- This version runs on a real node with fred 1507.

### Known limitations

- That slow searches are the reason for each user who receives nothing is not proven: the node of such a user could
  not be examined.
- The known limitations of 0.4 remain.

## 0.4 (version 27)

The database is H2 instead of db4o: Freetalk copies the old one at its first start (#81). The web interface is
new, with ideas from newsreaders and from FMS (#175). Freetalk needs Java 11 or later, and works without a
change of the `wrapper.conf` of the node.

### Change of behaviour

- **Freetalk stores its data with the SQL database H2 instead of db4o**, which is not maintained
  anymore (#81). When the new version starts for the first time it copies everything from
  `Freetalk.db4o` to `Freetalk.mv.db`, and compares both. This takes a few seconds.
  - `Freetalk.db4o` is kept but not used anymore. It contains private keys, like the new file. It can be
    deleted once the new version works.
  - If the copy fails, Freetalk continues to use `Freetalk.db4o`, logs the reason and tries again at the
    next start.
  - An older version of Freetalk still opens `Freetalk.db4o`, but does not know what happened since the
    copy. If the new version is used again after that, it continues with `Freetalk.mv.db`.
  - What was saved is kept if the node is killed, if the power fails or if the disk is full. This was
    tested with 660 kills and 19,200 simulated power failures.
  - Do not replace H2 in the JAR by another version: older ones lost data in these tests.
  - **Do not skip this version if you want to keep your data:** db4o is only contained for this copy, and
    0.5 will be without it (#208). To update from 0.3 to 0.5, start 0.4 once before.
- **Freetalk needs Java 11 or later.** A node which runs with Java 8 cannot load it anymore, and says
  that the plugin seems to require a later Java version. The page "Statistics" of the node shows its
  version of Java. The option `--add-opens` in the `wrapper.conf` of the node is not needed by Freetalk
  anymore, but still by WebOfTrust with Java 16 or later.

### Web interface

- The French translation is complete, and its old texts were corrected (#175).
- **Choose boards:** only the languages which have boards are offered, instead of 6,928 languages. The page
  had 487 KB for 56 boards. The boards are grouped by hierarchy (`deu.*`, `eng.*`), can be searched, and
  can be limited to the subscribed or the new ones. There is one button per board, for subscribing or
  unsubscribing. An orange dot marks boards with unread messages (#175).
- **Choose boards:** the number of messages of boards which are not subscribed counts only those which can
  probably be read. Messages whose download failed, or which are older than two years, are shown as lost. The
  date of the newest message shows whether a board is in use. Boards without readable messages are hidden at
  first, and the list can be sorted by the number of messages or by the latest message.
- **Your boards:** the list shows the description of each board, and the subject and author of its latest
  message. The names of boards with unread messages are bold and marked (#175).
- **Start page:** "Home" and "Your Boards" are one page now, "Your Boards". The old address of the list leads to it. A
  link below the list leads to the settings, which tell what to enter in a newsreader, with your own address.
  The messages waiting to be sent are those of the identity which is logged in, with a link to the outbox (#175).
- **After the installation** the start page says that Freetalk is loading, and offers to choose a language. This
  subscribes to the board for new users and to the test board of the language, for example `fra.accueil` and
  `fra.test`.
- **New board:** the languages which boards use already are at the top of the list, then about 160 others. A
  link shows all of them (#175).
- **Outbox:** shows for each message whether it is being sent, or when Freetalk starts to send it (#175).
- **Identities:** the page listed all known identities at once, several thousands. It shows 50 per page, with the number
  of messages and the date of the latest one. It can be searched and sorted, and begins with those which wrote messages
  (#175).
- **Statistics:** charts show the messages per month, the state of the known messages, and the authors and boards with
  the most messages. The version of Freetalk is at the top (#175).
- **Thread:** each message has a line with its title, date and number, for example #3, which is a link to
  the message. The buttons are together below the text (#175).
- "Headers" below a message shows its ID, address, boards and other data, as newsreaders do (#175).
- A link leads to the first unread message of a thread, from there to the next one, and from the last one back
  to the board (#175).
- Above the messages of a thread is the tree of its replies, as in a newsreader, with the author, the date and
  a marker for unread messages. It is closed if the thread has more than 20 messages (#175).
- The authors have small and plain pictures beside their name, instead of the large ones of WoT (#175).
- Each reply says to which message it is the answer, with a link to it (#175).
- Quotes have a bar on the left for each level, in different colours, instead of dashed boxes (#175).
- New identities are subscribed to `mul.test`, `eng.freenet` and `eng.freenet.freetalk`, so there is something to
  read and a place to try writing.
- A few small icons, in the colour of the text, mark the search, replies, the next unread message, messages which
  wait to be sent, and what is not downloaded yet.
- The release and build of Freetalk are at the bottom of each page.
- **Threads of a board:** a clearer list, with an orange dot and bold text for threads with unread messages.
  Long subjects wrap between words instead of within them (#175).
- **Threads of a board:** the link "Unread" shows only the threads with unread messages (#175).
- **Threads of a board:** a long list is split into pages of 50 threads, so large boards open faster (#175).
- "Mark all threads as read" and "as unread" are much faster on large boards (#175).
- The button "Cancel" of the page which deletes empty boards works again.

### Fixes

- After Freetalk was unloaded or updated, the node kept the old Freetalk in memory until its next restart, once for
  each update: Two pages stayed registered at the node, and network requests which were still running referenced it.
- The notice about a message which is not downloaded can be read with dark themes, too.
- The statistics counted too few messages of others: Your own messages were subtracted twice.
- The web interface adapts to small screens on the official version of the node, too. The node removed these
  rules from the stylesheet of Freetalk (#175).
- After a commit to the database failed, for example because the disk was full, Freetalk continues with
  what was saved before. The configuration could not be saved until the next start.
- **After a loss of the database of Freetalk, new messages are not published at old indices anymore.**
  Freetalk only looked in its database for the next index of the message lists of an own identity, so it
  started at 0 again. If the old list had fallen out of the network, the new one was inserted there,
  where nobody looks for it, and the low index replaced the right one in WoT. Now:
  - the next index is always higher than the one which the identity published in WoT;
  - an index lower than the one in WoT is never published;
  - the message lists are inserted once WoT told the index, i.e. when it has replied to Freetalk for the
    first time since Freetalk started. A list which was created before gets a new index if needed;
  - the own lists are looked for from that index too, so the old messages are found again if the
    network still has them.

### Compatibility

- The messages and message lists on the network do not change: 0.4 and older versions read each other.
- To go back to 0.3, load it again: It opens `Freetalk.db4o`, with the state before the update. What happened
  since then is only in `Freetalk.mv.db`: own messages, read messages, subscriptions and settings.
- FCP and NNTP do not change, except that the NNTP command `NEWGROUPS` lists the new boards. Its list was always
  empty (#158).
- The old addresses of the web interface still work.

### Tested

- Unit tests: 792 (CI on Linux and Windows, Java 11 to 25), 441 of them new. Those which use a database run with
  H2 and with db4o.
- An update of a node with 0.3: the subscriptions and a message which waited to be sent were kept.
- A copy of the database of a node in real use: 4,184 identities, 1,901 message lists, 193 boards and all
  messages were the same after the copy, which took 2.3 s.
- A new installation, also on a node without the option `--add-opens`.
- This version runs on a real node with fred 1507.

### Known limitations

- WebOfTrust, which Freetalk needs, still uses db4o. With Java 16 or later it needs the option `--add-opens`,
  which new installations of the node have.
- The page of the messages which were not fetched still lists the lost ones, and they cannot be retried by hand.
- The translations into German, Italian and Norwegian are incomplete: New texts are in English.
- Freetalk begins to send some minutes after its start, and others see a message after its message list is sent
  too. This takes up to half an hour.

## 0.3 (version 26)

A new user finds the recent messages of the other authors: their message lists are looked for from the
index which the authors publish in WoT, or which a reply refers to, instead of from index 0 (#152, #153).
Message lists and messages which stay not found are no longer retried forever (#154).

### Change of behaviour

- **Each own identity publishes the index of its latest message list in WoT**, as the identity property
  `Freetalk.MessageListIndex`. WoT inserts it with the identity, 1 to 3 hours after a change. Older
  versions ignore it.
- A new Freetalk looked for the message lists of each author from index 0, and checked the authors who
  had not posted for 30 days once per 12 hours, the first time at a random time. fred's lookup of a USK
  only advances a few editions at a time, so the recent lists of an author whose first lists fell out
  of the network were never found, and the first list of a new author was found up to 12 hours late.
  Now:
  - an author who publishes an index newer than its fetched lists is checked at once, before the other
    due checks, from that index; the subscription of a recent author is told about the edition;
  - for the authors who did not upgrade: a reply contains the address of the message list of its parent
    message and of its thread, `SSK@<author>/Freetalk|MessageList-<N>`. An index of another author
    which is newer than its fetched lists causes one check of that author from that index. The replier
    wrote that index, not the author: it never becomes the start of the regular checks and does not
    delay them. When the author is not known yet, which is common for a new user because the reply
    makes it known, the index waits an hour for WoT to fetch the author.
- **A message list or a message which failed 8 times with "Data not found"**, over at least 19 days
  of which the last three failures are one week apart, **is lost**: it is not retried anymore. A fetch
  which has been failing for weeks keeps its number of failures, so it is lost at its next failure.
  Other failures are retried as before. The statistics page shows the numbers of lost message lists and
  lost messages.

### Compatibility

- The database format stays version 4: 0.2 opens the database of 0.3. A lost fetch is stored as a date
  of next retry which never comes, so 0.2 does not retry it either.
- Only FCP messages which WoT 0.4.5 build0021 has are used: `SetProperty`, and the properties of the
  identities in the replies of `GetIdentitiesByScore`.

### Tested

- Unit tests: 351 (CI on Linux and Windows, Java 8 to 25), 26 of them new.
- On an isolated network of test nodes (Freetalk in FAST_DEBUG_MODE):
  - an author posted 15 message lists, then the datastores were wiped so that lists 0 to 14 were gone,
    and the author posted list 15. A new reader with 0.3 showed the message of list 15 after 4
    minutes; a new reader with 0.2 showed nothing in 30 minutes (7 checks from index 0);
  - the same with an author still on 0.2, to whose last message an author with 0.3 replied: a new
    reader with 0.3 showed the reply after 5 minutes and the message replied to after 7 minutes; a new
    reader with 0.2 showed nothing in 30 minutes.
- A build of these changes runs on a real node with fred 1507 and WoT 0.4.5 build0021: the index of
  the message lists of its identities was published in WoT.

### Known limitations

- An author with 0.2 or older whose first lists are gone, and to whose recent messages nobody with 0.3
  replied, is still not found by a new user until it upgrades.
- "Number of fetched message lists" on the statistics page still counts the empty lists which stand for
  the lists which could not be fetched, lost ones included. The page of the messages which were not
  fetched still lists the lost ones, and they cannot be retried by hand.
- The known limitations of 0.2 remain.

## 0.2 (version 25)

Messages are written in Markdown instead of BBCode (#121), and the pages of the web interface work on
small screens, with the dark FProxy themes and with screen readers (#83).

### Change of behaviour

- **The text of messages is Markdown.** BBCode is no longer parsed: a message written in BBCode by an
  older version shows its tags as text. Older versions show the Markdown of a message as plain text,
  which stays readable. The message format on the network does not change.
- Quoting a message writes a Markdown quote whose first line names the author and the message:
  `> **nickname@ID.freetalk** wrote (message <ID>):`. The author of a quote is now linked to the
  identity; it never was before because of a bug.

### Markdown

- Supported: headings, emphasis, strong, strikethrough, inline code, fenced and indented code blocks,
  quotes (nested), lists (bulleted, numbered, nested, task lists), tables with column alignment,
  horizontal rules, links, reference links and images, link and image titles, images inside links,
  footnotes, web addresses written as text, HTML entities, backslash escapes and line breaks.
- The help under the post forms lists the syntax.
- Rules which protect the readers:
  - **raw HTML is never rendered**: any HTML in the text is shown as text;
  - **an image is only inserted from a Freenet key** (CHK@, SSK@, USK@, KSK@), and only for an
    identity which enabled "Display images"; an image from any other address is shown as a link;
  - links are made only to Freenet keys, through FProxy, and to http(s) addresses, through the
    confirmation page of fred; any other address (`javascript:`, `data:`, `mailto:`, …) stays text;
  - the parser bounds nesting, table width and the number of footnotes and references, and its time
    grows linearly with the text.
- Headings of a message are below the title of the message in the outline of the page, and the
  anchors of footnotes are unique for each message of a thread.
- NNTP: the `>` quotes of an article are kept as posted. They were converted to and from BBCode.

### Web interface

- The styles are in `freetalk.css` instead of inline, and the colours of the thread page come from the
  FProxy theme: it is readable on `sky-dark-static`.
- The thread page is no longer a table: on a small screen the author is above the title. Message
  titles and the headers of the boxes are headings.
- On a small screen the lists of threads and boards show one block per row, and the other tables
  scroll sideways. Rows of buttons wrap.
- Forms have labels tied to their fields, and the radio buttons of the rating and of the identity
  wizard are grouped and named by their box.
- The content of the boxes inside a box is inside their content element: no empty gap under the
  header, and the theme's padding applies.

### Fixes

- FCP: the data of a `PutMessage` sent by a client is freed once the request is handled. fred logged
  "TempBucket not freed" for each message when Freetalk was unloaded (#103).
- A message list fetch which failed because of the network (route not found, overload, transfer
  failure) is logged at NORMAL level without a stack trace: Freetalk fetches it again later (#111).
- On the "Delete empty boards" page the buttons were outside their box.

### Compatibility

- The database format stays version 4 and the message XML format stays version 1: 0.1.2 can still
  open the database of 0.2.
- Only FCP messages which WoT 0.4.5 build0021 has are used.

### Tested

- Unit tests: 325 (CI on Linux and Windows, Java 8 to 25), 111 of them new. A test renders a complete
  Markdown test message, posted on a real node, and checks that no Markdown is left as text.
- Builds of these changes ran on a real node with fred 1507: messages were posted, inserted and
  fetched back.
- The pages were checked in a headless browser at 1100 and 380 pixels with the `clean` and
  `sky-dark-static` themes.

### Known limitations

- The Markdown help is in English only.
- No syntax highlighting of code blocks, e-mail addresses are not linked.
- Differences from CommonMark: a setext underline needs at least 3 characters, so that a signature's
  `--` does not make a heading; lists and quotes have no lazy continuation lines; a reference
  definition must fit on one line; only `~~` makes strikethrough.
- The known limitations of 0.1.2 remain.

## 0.1.2 (version 24)

The first message of a new author is no longer delayed by hours or days (#117).

### Changes

- On a node which had run Freetalk for some days, the first message of an author who never posted
  before was downloaded hours or days late, up to 7 days: its thread showed "Reply not downloaded".
  The old message list fetcher fetched the message list 0 of every wanted identity which had no message
  list yet. For an identity which had not posted, the fetch failed and stored an empty "ghost" list 0,
  so the new message lists were looked for from index 1, and the real list 0 was fetched only when the
  retry of the ghost list was due. Now:
  - an identity without any message list has no old list to fetch: its first list is found by the
    checks of the new message lists, from index 0, at most 12 hours after it was inserted;
  - at startup, the ghost lists of failed fetches which are above the newest message list of their
    author are deleted: the ones stored by the versions before. On a real node,
    3,456 of them, in less than a second. The ghost lists below a message list stay: they mark old
    lists which fell out of the network.
- The statistics of an identity were left invalid when the only list they counted was deleted and older
  lists of the identity existed below a gap.

### Compatibility

- The database format stays version 4. 0.1.2 only deletes objects at startup, so 0.1.1 can still open
  its database. What a node inserts does not change.
- Only FCP messages which WoT 0.4.5 build0021 has are used.

### Tested

- Unit tests: 214 (CI on Linux and Windows), 7 of them new.
- The startup cleanup on a copy of the database of a real node: 3,456 of its
  4,331 ghost lists deleted in 0.9 s, nothing to delete at the next startup (46 ms).

### Known limitations

- A ghost list 0 which is already below a message list of its author stays: that list 0 is fetched at
  the retry of the ghost list, as before, at most 7 days later.
- The known limitations of 0.1.1 remain.

## 0.1.1 (version 23)

Fixes for a node whose WoT database was emptied or restored (#112, #113), and a web interface which
keeps answering while Freetalk imports or deletes thousands of identities.

### Change of behaviour

- Freetalk no longer adds its context in WoT to **every** own identity of WoT. WoT publishes the
  contexts, so all identities of a user receiving the context at the same time told others that they
  belong to the same user. A poll now imports only the own identities which have the Freetalk context,
  and keeps the ones imported before. **An own identity which was never used with Freetalk must be
  enabled once** with the button "Use with Freetalk" of the log-in page. The identities created
  through Freetalk get the context at creation, as before.

### Changes

- Garbage collection of identities (#112): after WoT's database was emptied and the own identity
  restored, the first poll listed no identity, and Freetalk deleted all its identities, the own
  identity first with its subscriptions, in 18 minutes during which no page answered. Now:
  - own identities are never deleted automatically: the identities page shows the ones which WoT does
    not list anymore and lets the user delete them, and FCP `ListOwnIdentities` replies
    `MissingFromWoT=true` for them;
  - a poll which lists no identity, or not all own identities of Freetalk, is not used;
  - an identity is deleted only once it was missing from WoT during 3 days, also across restarts;
  - the deletion runs in batches of about 500 ms and releases the lock of the identity manager between
    them.
- Log-in page (#113): it waits for WoT instead of offering to create an identity while WoT is starting,
  busy or not loaded. Once WoT answered, it offers the own identities of Freetalk, then the other own
  identities of WoT ("Use with Freetalk"). The creation of an identity is a secondary choice.
- The identity creation wizard never creates the identity of a key which is used already: it offers to
  log in, links to the log-in page or to the restore of WoT, or asks to confirm that the key was never
  used as an identity (#113).
- Messages hidden after a restore of WoT: the messages already shown are no longer hidden while WoT
  does not know their author yet, e.g. while it imports its identities again. When identities become
  wanted again, their hidden messages are retried in one batch at most every 30 minutes, instead of
  waiting for the retry of each message, which could take up to 24 hours.
- A form sent after the session expired (after one hour), e.g. a rating or a reply, made a thread of
  fred loop forever at full CPU and the browser never got a reply. The redirection now answers
  "303 See Other".
- A slow WoT which keeps replying, e.g. while it imports its whole graph again, is no longer
  considered busy: the requests sent meanwhile no longer fail at once.
- Responsiveness of the web interface:
  - the identities of a poll of WoT are imported in batches, one transaction per batch instead of one
    per identity: importing 4,057 identities took 6.5 minutes, with pages taking 4 to 12 s;
  - the expired fetch failures are cleared in batches, and are now stored: before, every run cleared
    all of them again;
  - the pages get the own identity of the session, and the statistics page counts the identities,
    without the lock of the identity manager;
  - the thread page commits the read state only when it changes.
- Each identity imported from a poll is logged at level minor, so the summary of the import is not
  lost among thousands of lines.
- CI: the Windows runners no longer have `unzip`; the version of fred is read with `jar`.

### Compatibility

- The database format stays version 4. Identities store one new field, the time since which WoT does
  not list them; 0.1 ignores it, so 0.1 and 0.1.1 can open each other's database.
- Only FCP messages which WoT 0.4.5 build0021 has are used.

### Tested

- Unit tests: 207 (CI on Linux and Windows).
- A build of the same code (`v0.1-27-gdad9`, without the two last CI and test changes) runs on a
  node with fred 1507 and the WoT rewrite since 2026-12-11, where it replaced 0.1 on the same database.

### Known limitations

- A new message of an author which WoT does not know yet stays hidden, as in 0.1, until the batch
  which follows the time WoT lists the author again.
- After the own identity was restored into a WoT database which still knows the other identities,
  messages stay hidden until WoT has fetched the trust list of the own identity again, then come back
  with the next batch.
- Not tested on a node with WoT 0.4.5 build0021, Java 8, 17 or 25, nor on Windows and macOS apart from
  the unit tests (#80). The introduction puzzles are not fully tested yet (#79).

## 0.1 (version 22)

First release of this fork which is not a release candidate. Compared with 0.1-RC8: fixes found while
testing 0.1-RC8 on fred 1507 and fred-ng, the introduction puzzles while WoT is busy (#79), and the
preparation for Java versions which deny changes to final fields by reflection (#6).

### Changes

- Java 26 and later warn when reflection changes a final field, and a later Java will deny it
  (JEP 500). db4o sets the stored fields of the objects which it reads, and ignored the error, so
  Freetalk would have read its objects with empty fields. The fields which db4o stores are no longer
  `final` (#97), and the embedded db4o no longer writes the fields of `java.lang.Enum` into the enum
  constants (#98). On Java 26 and later the unit tests run with `--illegal-final-field-mutation=deny`.
- When WoT is busy, the introduction page no longer drops the solutions silently: it says how many
  were not sent and asks to enter them again in a few minutes (#104).
- A puzzle which was solved while the puzzles were being fetched is no longer shown again (#106).
- `WoTNewMessageListFetcher.stop()` threw a `ConcurrentModificationException` when checks were
  running: unloading Freetalk then stopped its termination, and the checks kept their USK lookups in
  the node (#108).
- When Freetalk refuses to start, its termination skips the parts which were never created instead of
  logging one `NullPointerException` per part (#99).
- The replies of WoT which arrive after Freetalk was unloaded are ignored (#102).
- The loss of the connection to WoT is logged once, not every 5 seconds (#100).
- An introduction task whose owner's number of trusters is not known yet waits for it, and is no
  longer logged as an error (#101).
- A request for a stylesheet which does not exist answers 404 instead of 500 with a stack trace
  (#107).
- CI: Linux with Java 8, 11, 17, 21 and 25, Windows with Java 8 and 25. macOS with Java 8 and 25 runs
  weekly or by hand (#96, #105).

### Compatibility

- The database format stays version 4, as in 0.1-RC8: db4o does not store the modifiers of a field.
  0.1-RC8 and 0.1 can open each other's database.

### Tested

- Unit tests: 141 (CI on Linux and Windows).
- A build of the same code (`v0.1-RC8-28-g6bf7`, version 22) ran on a fred-ng node, where it replaced
  0.1-RC8 on the same database, and was tested on a second machine before the release.
- Introduction puzzles while the lock of WoT is held by a test plugin, on two isolated nodes (fred
  1507, WoT 0.4.5 build0021): #104 and #106.

### Known limitations

- Those of 0.1-RC8: a rating can still keep WoT busy for a long time, which needs a change in WoT.
- Not tested on a node with Java 8, 17 or 25, nor on Windows and macOS apart from the unit tests
  (#80). The introduction puzzles are not fully tested yet (#79).

## 0.1-RC8 (version 21)

Freetalk never waits for WoT anymore: its requests to WoT are asynchronous (#78). Freetalk also keeps
far fewer permanent USK subscriptions (#82), answers FCP requests through fred's current plugin API
(#77), and fixes the display of message texts (#73) and smaller bugs (#75, #76).

### Changes

- Requests to WoT are sent with the asynchronous `FCPPluginConnection.send()` and their replies are
  matched by identifier. WoT counts as busy when a request which needs its lock has had no reply for
  3 s: Freetalk then sends nothing else but one probe until WoT replies. The poll runs at once when
  WoT is free again, at most one poll is outstanding, and the trust changes of ratings, the fetchers
  and the pages no longer wait for WoT. A reply which never arrives no longer stops the requests for
  2 hours: a request is considered lost 5 minutes after WoT replied to a later one (#87, #88, #89,
  #90, #92, #93).
- Fixed: when adding the messages of a board to a subscription failed on an author whose score was
  not known yet, the messages added before the failure were never shown in the subscription. These
  retries are now logged at NORMAL level instead of as errors (#90).
- Permanent USK subscriptions are kept only for own identities and for authors whose newest message
  is at most 30 days old. Every other wanted author is checked once every 12 hours by a single USK
  lookup, at most 32 at a time, which leaves nothing running in the node; an author found to have
  posted is subscribed again (#91).
- The FCP server of Freetalk uses `ServerSideFCPMessageHandler`. `FredPluginFCP` is kept, deprecated,
  for plugins which use the legacy `PluginTalker` (#86).
- The text of a message was shown with tabs before its first line and empty lines before the Reply
  button: fred indents the HTML of `div` and `td`, and the text is shown with `pre-wrap` (#74).
- The identity creation wizard no longer throws `NumberFormatException` on an invalid `Step`
  parameter: it shows the first step (#84).
- `SubscribedBoard.mDescription` no longer shadows `Board.mDescription`: it is renamed
  `mSubscriberDescription` in the database (#85).

### Changes for users

- The thread page shows the last known trust counts and scores at once, or "?" until a reload.
- Rating an author whose trust was not fetched yet fails with "Not fetched from WoT yet": retry a few
  seconds later. The reply page says when the trust is still being fetched.
- The introduction page shows the puzzles of the last fetch: on the first visit there may be none
  until a reload.
- Creating an identity still waits for WoT, at most 3 s in the web interface and 1 minute over FCP.
- A new message of an author who did not post for 30 days can take up to 12 hours to appear. Authors
  who posted recently are found as fast as before.

### Compatibility

- The database format changes from 3 to 4. 0.1-RC7 and older refuse a database opened by this
  version: to go back, restore a backup of the database made before the upgrade.
- Every `FCPPluginReply` of Freetalk now has a top-level `Success=true|false` field, which fred adds
  to replies; the other fields are unchanged. Plugins which call Freetalk with
  `FCPPluginConnection.sendSynchronous()` only receive the last message of the replies made of
  several messages (`List*`): they should use `send()`.

### Tested

- Unit tests on Java 8, 11, 17 and 21 (CI): 132 tests.
- Isolated node (fred 1507, WoT 0.4.5 build0021) with a test plugin which holds the lock of WoT for
  300 s: the pages answered in 0.01 to 0.2 s, a rating was sent to WoT once and applied when WoT
  replied after 298 s, and the poll resumed in the same second.
- Two connected isolated nodes, with the delays of #91 shortened in the test build: an author whose
  newest message was older than the limit was checked, not subscribed; his new message was found by a
  check about 2 minutes after its insertion and he was subscribed again; the number of USK fetchers of the
  node went back to its previous value after each check.
- FCP on fred 1507, before and after #86: the replies of the read and write messages were identical
  apart from the `Success` field.
- A copy of a real format 3 database (22 subscribed boards) was upgraded to format 4 with its values
  kept; a build of the previous code then refused it as expected.

### Known limitations

- Those of 0.1-RC7: a rating can still keep WoT busy for a long time, which needs a change in WoT.
- Not tested on a node: introduction puzzles, and subscribing while the score of an author is not
  known yet (unit tests only). The load of a real node with about 4,100 wanted identities was not
  measured after #91.

## 0.1-RC7 (version 20)

Freetalk stays usable while WoT is busy for a long time (#68). Seen on the real node with 0.1-RC6: a
rating made WoT compute scores under its global lock for more than 40 minutes. The pages of Freetalk
kept answering, but Freetalk sent its requests again and again, and each one stayed blocked in WoT.

### Changes

- When WoT does not reply in time but is still loaded, Freetalk keeps the connection and remembers
  the request. Until WoT replies to it, Freetalk sends no other request: the calls fail at once, the
  poll is skipped, and the trust changes are sent later. When the late reply arrives, Freetalk polls
  at once and sends the pending trust changes. The Ping of each poll, which WoT answers without its
  lock, checks that the connection is alive; after 2 hours the request is not waited for anymore
  (#69).
- The web interface waits at most 3 s for WoT, instead of 60 s, and not at all while WoT has not
  replied to a previous request. A thread page then shows the last known trust counts at once (#70).

### Changes for users

- While WoT is busy, the rating form says so instead of asking to check that WoT is loaded.
- If WoT is busy when an identity is created, the page says that WoT will probably still create it
  and that it must not be created again: it appears on the login page when WoT replies.

### Tested

- Unit tests on Java 8, 11, 17 and 21 (CI): 91 tests.
- Isolated node (fred 1507, WoT 0.4.5 build0021, shortened delays) with a test plugin which holds the
  lock of WoT for 5 minutes: Freetalk sent 3 requests while WoT was busy instead of one more per
  attempt; removing a rating, rating, the thread and board pages answered in 0.01 to 0.02 s; creating
  an identity answered in 3 s with the new message, and the identity was imported when WoT replied.
  When WoT released its lock, the late replies arrived, the trust change was sent once, and the poll
  resumed in the same second.

### Known limitations

- A rating can still keep WoT busy for a long time, and with it Sone and the pages of WoT. WoT
  updates the scores incrementally from the changed trust, but it recomputes an identity each time
  one of its trusters changes, and each recomputation reads the score of each of its trusters from
  its database: the cost grows with the square of the number of trusts an identity receives. A trust
  given to an identity which trusts many others changes the rank of a large part of the web of trust.
  This needs a change in WoT.

## 0.1-RC6 (version 19)

Freetalk polls WoT the way Sone does, and stays usable while WoT is slow. Seen on a real node: one
trust change kept WoT busy for more than 25 minutes under its global lock, and the web interface of
Freetalk 0.1-RC5 stopped answering because it waited for WoT while holding its own locks.

### Changes

- Every 60 s, Freetalk sends `GetOwnIdentities`, then per own identity `GetIdentitiesByScore` with
  `Truster`, `Selection` `+` then `-`, `Context=Freetalk` and `WantTrustValues=true`, like Sone. It
  keeps the replies in memory: the score and trust of each identity in the view of each own
  identity (#49, #50, #56, #58). These are the only messages it sends to WoT periodically.
- Scores and trusts are read from this snapshot, without asking WoT. `GetIdentity` is only sent
  before the first poll, for own identities, which WoT never lists, and for a score which changed
  after a trust given in Freetalk, until the next poll (#52, #57).
- Identities are imported from the snapshot at each poll, instead of the hourly
  `GetIdentitiesByScore` of all identities (#51, #59).
- No message is sent to WoT while Freetalk holds one of its locks: the login, board and thread
  pages, the fetchers, the import of own identities, the creation of an identity and the
  introduction puzzles do their WoT calls before taking their locks, or in the background (#60, #64).
- The counts of trusts given and received shown on a thread page are cached for 5 minutes. The page
  waits at most 3 s for WoT, then shows the last known counts or "? / ?" (#61, #65).
- A rating is stored at once with the absolute trust value to set in WoT, and sent to WoT in the
  background. It is sent again after a failure, a timeout or a restart, and since the value is
  absolute it is never applied twice. Two ratings of the same author add up even before the first
  is sent. Removing a rating works the same way (#62, #63).

### Changes for users

- A trust given in WoT or in Freetalk takes effect in Freetalk within about a minute: an author
  whose score crosses 0 is fetched or stopped at the next poll. A new identity appears within about
  a minute.
- An identity which no own identity wants anymore (score below 0 for all of them, or Freetalk
  context removed) is deleted with its messages within minutes instead of about an hour. This
  deletion is not new.
- Rating a message no longer waits for WoT. Until the trust is sent, the remove button says the
  rating was not yet sent to WoT.

### Compatibility

- The database format does not change. A rating stored by this version and not yet sent to WoT
  looks sent to 0.1-RC5, which never sends it.

### Tested

- Unit tests on Java 8, 11, 17 and 21 (CI): 87 tests.
- Two connected isolated nodes (fred 1507, WoT 0.4.5 build0021, shortened delays): one poll per
  period and no other periodic message to WoT; a trust of -100 then +100 given in WoT stopped then
  started the fetching of the author within 11 s and 1 s; WoT unloaded and loaded while Freetalk
  runs: pages answered, polls resumed at once; 20 restarts of a node: WoT and Freetalk loaded every
  time, no error. On the final code: a rating given while WoT was unloaded answered at once, survived a
  restart of the node and was sent once when WoT came back (trust 100 to 90); removing it sent the
  previous trust once (90 to 100); a thread page asked WoT for the trust counts on the first view
  only; creating an identity and logging in with it worked, and the next poll counted it.

## 0.1-RC5 (version 18)

Performance: Freetalk calls WoT much less often, never while it holds its database lock when it
can avoid it, and writes much less to its database.

### Changes

- Scores and trusts from WoT are cached for 5 minutes, including the absence of a value, for all
  identities of a node. The cache existed but was never read. A thread page asks WoT once per
  author instead of up to 7 times per message (#34, #39).
- Before adding or rechecking messages of a subscribed board, and before subscribing to a board,
  Freetalk gets the score of each author once, without holding any lock. The web interface, FCP,
  NNTP and the fetchers no longer wait for WoT while messages are added (#35, #40).
- The fetcher of old message lists searches its candidates once per run, in the database first,
  and asks for scores only for identities which have such a list. It no longer searches all
  identities after each finished fetch, nor while WoT is disconnected, which logged an error per
  identity (#36, #41).
- The hourly import of identities from WoT no longer writes and commits every known identity:
  about 4,000 commits per hour less on a real node (#37, #42).
- Freetalk subscribes to the message lists of the own identities and of the identities with a
  score of 0 or more only, instead of every identity with the Freetalk context. They are taken
  from WoT once per hour, one call per own identity (#38, #44).

### Changes for users

- A new identity is fetched at the next hourly update instead of as soon as it is imported. A
  rating which makes the score of an author cross 0 takes effect within minutes.
- `TODO.md` is no longer part of the repository (#43).

### Tested

- Unit tests on Java 8, 11, 17 and 21 (CI): 46 tests.
- Two connected isolated nodes (fred 1507, WoT 0.4.5 build0021): Freetalk subscribed to no other
  identity until WoT knew it, then to exactly the one with score 100; a thread posted on one node
  was shown on both.

### Known limitations

- Those of 0.1-RC4.
- On a network too small to confirm that data does not exist, the fetcher of old message lists
  logs "Route not found" errors, as before.

## 0.1-RC4 (version 17)

### Fixes

- Startup: Freetalk uses its own copy of db4o, renamed to the package `plugins.Freetalk.db4o`,
  instead of sharing the db4o of the node with the other plugins. Freetalk or another plugin which
  uses db4o, e.g. Freereader, could fail to load with a `NullPointerException` in db4o when the node
  started them at the same time (#5, #30). Waiting for WoT to start (#7) stays.
- Database: the file keeps the original names of db4o, so existing databases open, and stay
  readable by earlier versions.

### Changes

- Build: Gradle compiles db4o itself instead of running the Ant script of db4o. The build fails
  if a class uses `com.db4o`. The fred JARs can be given with `-PfredOutput`.

### Tested

- Unit tests on Java 8, 11, 17 and 21 (CI): 41 tests.
- Databases written, written to and defragmented by this version and by an earlier one are read
  with the same content by both.

### Known limitations

- Those of 0.1-RC3, except #5.

## 0.1-RC3 (version 16)

Fixes of bugs found while testing 0.1-RC1. Each one has its own unit test, unless noted.

### Fixes: FCP

- `PutMessage`: `ParentID` without `ParentThreadID` is refused, as the comment in the code said,
  instead of silently creating a new thread. `ParentThreadID` is now documented (#22).
- `PutMessage` can reply in a thread whose first message is missing, like the web interface (#24).
- `SubscribeToBoard` and `UnsubscribeFromBoard` reply on success: `SubscribeToBoardReply` with
  `Subscribed=true`, `UnsubscribeFromBoardReply` with `Unsubscribed=true` (#16).
- `ListThreadMessages` works without `ThreadID`, as documented (#20).
- `GetMessage` with an unknown `MessageIndex`: the error names the index; its description was
  `null` (#18).
- Messages which arrive after Freetalk was terminated are not processed anymore (#14).

### Fixes: web interface

- GET `/ChangeTrust` and `/IntroduceIdentity` without `TaskID` caused HTTP 500 (#15). Checked on an
  isolated node.
- The outbox showed the messages of all own identities instead of the logged-in one (#17).
- Quoting: a tag attribute followed by text without a space swallowed the text, for example
  `[quote author="x"]text` or `[url uri=X]link[/url]` (#19).
- A reply dated before its parent (wrong clock) was shown before it. Only the display changes (#25).

### Fixes: other

- Creating an own identity with given URIs did not report a failure to store it (#21). The error
  case was not reproduced.
- NNTP: the port is a setting, `NNTP.Port` on the settings page, 1199 by default (#23). Checked on
  an isolated node.

### Changes for FCP clients

- A client which sent `ParentID` alone got a new thread; it now gets an error (#22).
- `SubscribeToBoard` and `UnsubscribeFromBoard` now send a reply (#16).

### Tested

- Unit tests on Java 8, 11, 17 and 21 (CI): 40 tests.

### Known limitations

- Those of 0.1-RC1, except the fixed bugs above.
- Not fixed: `SubscribedBoard.mDescription` shadows `Board.mDescription` (the fix would change the
  database format, and no query uses the field); `DatabaseClosedException` messages at node
  shutdown if WoT stops first (not reproduced).

## 0.1-RC2 (version 15)

No change to the code of the plugin since 0.1-RC1. Tagged on the branch `release-0.1-RC2`.

### Changes

- Build: Gradle initializes the db4o submodule itself, so a clone made without `--recursive` builds,
  and `./gradlew clean` works on a fresh clone. Taken from xor's fork (#26).
- Version: real version 15, marketing version "0.1-RC2".

### Tested

- Unit tests on Java 8, 11, 17 and 21 (CI).

## 0.1-RC1 (version 14)

Goal (issue #3): run Freetalk on a node built from the official `next` branch of hyphanet/fred
(build 1507), with the current Web of Trust (build0021), by changing only Freetalk.

### Fixes

- Startup: Freetalk waits until WoT is running before it opens its database. Loading sometimes
  failed with a `NullPointerException` in db4o: 10 failures in 550 starts before, 0 in 550 after
  (#7).
- WoT: Freetalk talks to WoT through `FCPPluginConnection` instead of `PluginTalkerBlocking`, which
  could deliver a reply to the wrong caller and blocked for 10 minutes when WoT was reloaded (#8).
- NNTP: unloading Freetalk with the NNTP server enabled hung, and the node needed 102 s to stop
  instead of 4 s. If binding the port failed, the server thread looped forever (#9).
- Own messages: a message you posted was not shown in its board after it was inserted (#11).
- FCP: creating a thread with `PutMessage` failed with a `NullPointerException` (#1).
- Tests: `WoTMessageManagerTest.testThreading()` failed on fast machines (#10).

### Other changes

- Version: real version 14, so that fred does not take this JAR for the official build0013.
  Marketing version "0.1-RC1" (#13).
- Build: Gradle wrapper 8.14.5 (#12).
- CI: works again, on Linux with Java 8, 11, 17 and 21 (#12).

### Tested

- Unit tests on Java 8, 11, 17 and 21 (CI).
- Two isolated nodes on fred `next` with the JVM options of the official `wrapper.conf`, Java 21:
  start, identities and trust, threads and replies by the web interface, FCP and NNTP, unloading
  and reloading Freetalk, reloading WoT, node shutdown. Most of it also on Java 11, 24 and 27.
- Real network, two nodes: a message posted on one node is shown in its board about 5 minutes after
  its insertion. A message from the other node had not arrived yet when this version was tagged:
  before it can be fetched, Web of Trust must publish the author's identity with the Freetalk
  context, which it does 1 to 3 hours after the change.

### Known limitations

- Not tested: Java 17 and 25 on a node, Java 8 on a node, Windows, macOS.
- WoT was tested as the WebOfTrustTesting plugin and loaded from a file, not as the official
  WebOfTrust plugin.
- Freereader also uses db4o and starts at the same time: the startup race with it is not covered
  (#5).
- Java 27 warns that db4o writes `final` fields by reflection; a later Java may refuse it (#6).
- Bugs which were found but not fixed yet are planned for 0.1-RC3.
