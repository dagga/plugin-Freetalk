package plugins.Freetalk.ui.web;

import java.util.Collections;
import java.util.List;

import plugins.Freetalk.Configuration;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.WoT.WoTIdentityManager;
import plugins.Freetalk.WoT.WoTIdentityManager.IntroductionPuzzle;
import plugins.Freetalk.WoT.WoTIdentityManager.TrustCounts;
import plugins.Freetalk.WoT.WoTOwnIdentity;
import plugins.Freetalk.exceptions.NoSuchTaskException;
import plugins.Freetalk.exceptions.WoTDisconnectedException;
import plugins.Freetalk.tasks.PersistentTaskManager;
import plugins.Freetalk.tasks.WoT.IntroduceIdentityTask;
import freenet.clients.http.RedirectException;
import freenet.l10n.BaseL10n;
import freenet.support.HTMLNode;
import freenet.support.Logger;
import freenet.support.api.HTTPRequest;

public final class IntroduceIdentityPage extends TaskPage {
	
	protected final int mNumberOfPuzzles;
	
	private final WoTIdentityManager mIdentityManager;
	
	private final boolean mWasPostponed;

	/**
	 * The amount of solutions which the user entered but which were not sent to WoT because it is busy or not loaded, see
	 * {@link WoTIdentityManager#solveIntroductionPuzzle(WoTOwnIdentity, String, String)}: The page tells the user to enter them again.
	 */
	private final int mUnsentSolutionCount;
	
	public IntroduceIdentityPage(WebInterface myWebInterface, WoTOwnIdentity myViewer, String myTaskID, int numberOfPuzzles, BaseL10n _baseL10n) {
		super(myWebInterface, myViewer, myTaskID, _baseL10n);
		
		mIdentityManager = (WoTIdentityManager)mFreetalk.getIdentityManager();
		
		mNumberOfPuzzles = numberOfPuzzles;
		mWasPostponed = false;
		mUnsentSolutionCount = 0;
	}

	public IntroduceIdentityPage(WebInterface myWebInterface, WoTOwnIdentity viewer, HTTPRequest request, BaseL10n _baseL10n) {
		super(myWebInterface, viewer, request, _baseL10n);

		mIdentityManager = (WoTIdentityManager)mFreetalk.getIdentityManager();

		final PersistentTaskManager taskManager = mFreetalk.getTaskManager();

		synchronized(taskManager) {
			final IntroduceIdentityTask myTask = getTask(taskManager);

			if(request.isPartSet("Postpone")) {
				myTask.onHideForSomeTime();
				mNumberOfPuzzles = 0;
				mWasPostponed = true;
				mUnsentSolutionCount = 0;
				return;
			}
		}

		mWasPostponed = false;

		if(!request.isPartSet("SolvePuzzles")) {
			// We received an invalid request
			mNumberOfPuzzles = 0;
			mUnsentSolutionCount = 0;
			return;
		}

		// Not while holding the lock of the task manager: Each solution is sent to WoT, without waiting for WoT.
		int solvedCount = 0;
		int unsentCount = 0;
		int idx = 0;

		while(request.isPartSet("PuzzleID" + idx)) {
			String id = request.getPartAsString("PuzzleID" + idx, 128);
			String solution = request.getPartAsString("Solution" + id, 32); /* TODO: replace "32" with the maximal solution length */

			if(!solution.trim().equals("")) {

				try {
					mIdentityManager.solveIntroductionPuzzle((WoTOwnIdentity)mOwnIdentity, id, solution);
					++solvedCount;
				}
				catch(WoTDisconnectedException e) {
					// Also a WoTBusyException: The puzzle stays on the page, the user must enter the solution again later.
					Logger.normal(this, "solveIntroductionPuzzle() failed, WoT is busy or not loaded", e);
					++unsentCount;
				}
				catch(Exception e) {
					/* The identity or the puzzle might have been deleted here */
					Logger.error(this, "solveIntroductionPuzzle() failed", e);
				}
			}
			++idx;
		}
		mUnsentSolutionCount = unsentCount;

		synchronized(taskManager) {
			final IntroduceIdentityTask myTask = getTask(taskManager);

			for(int i = 0; i < solvedCount; ++i)
				myTask.onPuzzleSolved();

			mNumberOfPuzzles = myTask.getNumberOfPuzzlesToSolve();
		}
	}

	/** You have to synchronize on the task manager when using this function. */
	private IntroduceIdentityTask getTask(PersistentTaskManager taskManager) {
		try {
			return (IntroduceIdentityTask)taskManager.getTask(mTaskID);
		} catch(NoSuchTaskException e) {
			throw new IllegalArgumentException(e);
		}
	}

	protected void showPuzzles() throws RedirectException {
		HTMLNode contentBox = addAlertBox(l10n().getString("IntroduceIdentityPage.IntroduceIdentity.Header"));
		
		List<IntroductionPuzzle> puzzles = null;
		int trusterCount = 0;
		
		try {
			// Does not wait for WoT: The puzzles and the count are fetched in the background, the next page shows them.
			puzzles = mIdentityManager.getIntroductionPuzzles((WoTOwnIdentity)mOwnIdentity, mNumberOfPuzzles);
			final TrustCounts counts = mIdentityManager.getTrustCounts(Collections.singleton(mOwnIdentity)).get(mOwnIdentity.getID());
			if(counts != null)
				trusterCount = counts.trustedBy + counts.distrustedBy;
		} catch (Exception e) {
			Logger.error(this, "getIntroductionPuzzles() failed", e);

			new ErrorPage(mWebInterface, mOwnIdentity, mRequest, l10n().getString("IntroduceIdentityPage.IntroduceIdentity.ObtainingPuzzlesFailed"), e, l10n()).addToPage(contentBox);
			return;
		}
		
		HTMLNode p;

		if(mUnsentSolutionCount > 0) {
			contentBox.addChild("p", "class", "error", l10n().getString("IntroduceIdentityPage.IntroduceIdentity.SolutionsNotSent",
					"count", Integer.toString(mUnsentSolutionCount)));
		}
		
		if(trusterCount > 0) {
		    String trnsl = l10n().getString(
		            "IntroduceIdentityPage.IntroduceIdentity.ReceivedLowTrust",
		            "trustcount",
		            Integer.toString( mFreetalk.getConfig().getInt(Configuration.MINIMUM_TRUSTER_COUNT )));
			p = contentBox.addChild("p", trnsl);
		} else {
			p = contentBox.addChild("p", l10n().getString("IntroduceIdentityPage.IntroduceIdentity.ReceivedNoTrust"));
		}
		
		if(puzzles.size() > 0 )
			p.addChild("#", " " + l10n().getString("IntroduceIdentityPage.IntroduceIdentity.SolveAvailablePuzzles") + ":");
		else
			p = contentBox.addChild("p", l10n().getString("IntroduceIdentityPage.IntroduceIdentity.SolvePuzzlesLater"));
		
		HTMLNode solveForm = mFreetalk.getPluginRespirator().addFormChild(contentBox, Freetalk.PLUGIN_URI + "/IntroduceIdentity", "SolvePuzzles");
		solveForm.addChild("input", new String[] { "type", "name", "value", }, new String[] { "hidden", "TaskID", mTaskID });

		if(puzzles.size() > 0 ) {
			int counter = 0;
			for(IntroductionPuzzle puzzle : puzzles) {
				addPuzzle(solveForm, counter, puzzle.ID, l10n().getString("IntroduceIdentityPage.IntroduceIdentity.Puzzle",
					"number", Integer.toString(counter + 1)));
				++counter;
			}
			
			solveForm.addChild("input", new String[] { "type", "name", "value" }, new String[] { "submit", "SolvePuzzles",
					l10n().getString("IntroduceIdentityPage.IntroduceIdentity.Submit") });
		}

		solveForm.addChild("input", new String[] { "type", "name", "value" }, new String[] { "submit", "Postpone", 
				l10n().getString("IntroduceIdentityPage.IntroduceIdentity.Postpone") });
	}
	
	/**
	 * Adds a puzzle and the field for its solution. The image is in the label of the field: A click on it focuses the field, and a screen
	 * reader reads its alternative text, the number of the puzzle, with the field.
	 */
	static HTMLNode addPuzzle(HTMLNode form, int counter, String puzzleID, String alternativeText) {
		// As many puzzles per row as fit into the browser window, see freetalk.css
		final HTMLNode cell = form.addChild("div", "class", "puzzle");
		cell.addChild("input", new String[] { "type", "name", "value", }, new String[] { "hidden", "PuzzleID" + counter, puzzleID });
		final HTMLNode label = cell.addChild("label");
		label.addChild("img", new String[] { "src", "alt" }, new String[] { Freetalk.PLUGIN_URI + "/GetPuzzle?PuzzleID=" + puzzleID, alternativeText });
		label.addChild("br");
		label.addChild("input", new String[] { "type", "name", "size"}, new String[] { "text", "Solution" + puzzleID, "10" });
		return cell;
	}

	protected void showTaskWasPostponedMessage() {
		HTMLNode contentBox = addContentBox(l10n().getString("IntroduceIdentityPage.TaskWasPostponed.Header"));
		contentBox.addChild("#", l10n().getString("IntroduceIdentityPage.TaskWasPostponed.Text"));		
	}
	
	protected void showEnoughPuzzlesSolvedMessage() {
		HTMLNode contentBox = addContentBox(l10n().getString("IntroduceIdentityPage.EnoughPuzzlesSolved.Header"));
		contentBox.addChild("#", l10n().getString("IntroduceIdentityPage.EnoughPuzzlesSolved.Text"));
	}

	@Override public void make() throws RedirectException {
		if(mNumberOfPuzzles > 0) {
			showPuzzles();
		} else {
			if(mWasPostponed) 
				showTaskWasPostponedMessage();
			else
				showEnoughPuzzlesSolvedMessage();
		}
	}
}
