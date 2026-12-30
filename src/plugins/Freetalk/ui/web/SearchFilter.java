/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.ui.web;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;

import plugins.Freetalk.Board;
import plugins.Freetalk.Freetalk;
import plugins.Freetalk.Message;
import plugins.Freetalk.MessageSearch;
import plugins.Freetalk.SearchText;
import freenet.support.HTMLNode;
import freenet.support.api.HTTPRequest;

/**
 * What the user entered on the {@link SearchPage}, the order of the results, and the page of them. It is in the URI of the page, so it can be
 * bookmarked. The values are kept as they were entered, also the wrong ones, so the user can correct them.
 */
final class SearchFilter {

	static final int MAX_AUTHOR_LENGTH = 128;

	/** More than a date has, so a wrong one is not cut to a valid one. */
	private static final int MAX_DATE_LENGTH = 32;

	/** Names of the parameters in the URI, and of the controls of the form. */
	static final String TEXT = "Text";
	static final String SUBJECT = "Subject";
	static final String AUTHOR = "Author";
	/** See {@link MessageSearch#setAuthorID(String)}. */
	static final String AUTHOR_ID = "AuthorID";
	static final String BOARD = "Board";
	static final String FROM = "From";
	static final String TO = "To";
	static final String SORT = "Sort";
	static final String ORDER = "Order";
	/** See {@link MessageSearch#setArrivedUntil(Date)}, in milliseconds. */
	static final String UNTIL = "Until";
	static final String PAGE = "Page";

	/** By name. Without the ones which have the default value. */
	private final Map<String, String> mParameters;

	/** Is made of the whole text, so it knows whether it was too long. */
	private final SearchText mSearchText;

	private SearchFilter(Map<String, String> parameters, SearchText text) {
		mParameters = parameters;
		mSearchText = text;
	}

	/** All messages of an identity. */
	static SearchFilter ofAuthor(String identityID) {
		final Map<String, String> parameters = new LinkedHashMap<String, String>();
		put(parameters, AUTHOR_ID, identityID, MAX_AUTHOR_LENGTH);
		return new SearchFilter(parameters, new SearchText(""));
	}

	/** Nothing but the board, for which the user can enter other criteria. */
	static SearchFilter ofBoard(String boardName) {
		final Map<String, String> parameters = new LinkedHashMap<String, String>();
		put(parameters, BOARD, boardName, Board.MAX_BOARDNAME_TEXT_LENGTH);
		return new SearchFilter(parameters, new SearchText(""));
	}

	static SearchFilter parse(HTTPRequest request) {
		final Map<String, String> parameters = new LinkedHashMap<String, String>();
		final String text = request.getParam(TEXT);
		put(parameters, TEXT, text, SearchText.MAX_LENGTH);
		put(parameters, SUBJECT, request.getParam(SUBJECT), Message.MAX_MESSAGE_TITLE_TEXT_LENGTH);
		put(parameters, AUTHOR_ID, request.getParam(AUTHOR_ID).trim(), MAX_AUTHOR_LENGTH);
		if(!parameters.containsKey(AUTHOR_ID)) // It has one name only, and then the form has no field for the name
			put(parameters, AUTHOR, request.getParam(AUTHOR), MAX_AUTHOR_LENGTH);
		put(parameters, BOARD, request.getParam(BOARD), Board.MAX_BOARDNAME_TEXT_LENGTH);
		put(parameters, FROM, request.getParam(FROM), MAX_DATE_LENGTH);
		put(parameters, TO, request.getParam(TO), MAX_DATE_LENGTH);

		MessageSearch.Sort sort = MessageSearch.Sort.Date;
		for(MessageSearch.Sort value : MessageSearch.Sort.values()) {
			if(value.name().equals(request.getParam(SORT)))
				sort = value;
		}
		final String order = request.getParam(ORDER);
		putOrder(parameters, sort, order.equals("Descending") || isDescendingByDefault(sort) && !order.equals("Ascending"));

		if(request.getParam(UNTIL).matches("[0-9]{1,15}"))
			parameters.put(UNTIL, request.getParam(UNTIL));
		return new SearchFilter(parameters, new SearchText(text)).withPage(PageLinks.parse(request.getParam(PAGE)));
	}

	private static void put(Map<String, String> parameters, String name, String value, int maxLength) {
		String result = value;
		if(result.length() > maxLength) // Do not keep half of a character which consists of two
			result = result.substring(0, Character.isHighSurrogate(result.charAt(maxLength - 1)) ? maxLength - 1 : maxLength);
		if(!result.trim().isEmpty())
			parameters.put(name, result);
	}

	private static void putOrder(Map<String, String> parameters, MessageSearch.Sort sort, boolean descending) {
		if(sort != MessageSearch.Sort.Date)
			parameters.put(SORT, sort.name());
		else
			parameters.remove(SORT);
		if(descending != isDescendingByDefault(sort))
			parameters.put(ORDER, descending ? "Descending" : "Ascending");
		else
			parameters.remove(ORDER);
	}

	/** The newest messages first, but names from A to Z. */
	private static boolean isDescendingByDefault(MessageSearch.Sort sort) {
		return sort == MessageSearch.Sort.Date;
	}

	/** @return What the user entered, empty if nothing. */
	String get(String name) {
		return mParameters.getOrDefault(name, "");
	}

	SearchText getSearchText() {
		return mSearchText;
	}

	MessageSearch.Sort getSort() {
		return mParameters.containsKey(SORT) ? MessageSearch.Sort.valueOf(mParameters.get(SORT)) : MessageSearch.Sort.Date;
	}

	boolean isDescending() {
		return mParameters.containsKey(ORDER) ? mParameters.get(ORDER).equals("Descending") : isDescendingByDefault(getSort());
	}

	/** @return Null if the parameter is missing. */
	Date getArrivedUntil() {
		return mParameters.containsKey(UNTIL) ? new Date(Long.parseLong(mParameters.get(UNTIL))) : null;
	}

	/** @return May be larger than the last page. */
	int getPage() {
		return mParameters.containsKey(PAGE) ? Integer.parseInt(mParameters.get(PAGE)) : 1;
	}

	/** @return True if the user entered something to search for. The order alone is nothing. */
	boolean hasCriterion() {
		for(String name : new String[] { TEXT, SUBJECT, AUTHOR, AUTHOR_ID, BOARD, FROM, TO }) {
			if(mParameters.containsKey(name))
				return true;
		}
		return false;
	}

	/** @return True if nothing else than the identity was entered. */
	boolean hasOnlyAuthorID() {
		return mParameters.containsKey(AUTHOR_ID) && !withoutAuthorID().hasCriterion();
	}

	/**
	 * @param name {@link #FROM} or {@link #TO}
	 * @return Null if the user entered none.
	 * @throws DateTimeParseException If there is no such day.
	 */
	LocalDate getDay(String name) throws DateTimeParseException {
		if(!mParameters.containsKey(name))
			return null;
		final String day = mParameters.get(name).trim();
		// LocalDate also has years with more digits, for which there is no Date
		if(!day.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))
			throw new DateTimeParseException("Not a day", day, 0);
		return LocalDate.parse(day);
	}

	/** Like the following ones, starts at the first page and with the messages which arrived meanwhile. */
	SearchFilter withSort(MessageSearch.Sort sort) {
		return withOrder(sort, isDescendingByDefault(sort));
	}

	SearchFilter withoutAuthorID() {
		final Map<String, String> parameters = new LinkedHashMap<String, String>(mParameters);
		parameters.remove(AUTHOR_ID);
		parameters.remove(UNTIL);
		parameters.remove(PAGE);
		return new SearchFilter(parameters, mSearchText);
	}

	SearchFilter withOrder(MessageSearch.Sort sort, boolean descending) {
		final Map<String, String> parameters = new LinkedHashMap<String, String>(mParameters);
		parameters.remove(UNTIL);
		parameters.remove(PAGE);
		putOrder(parameters, sort, descending);
		return new SearchFilter(parameters, mSearchText);
	}

	SearchFilter withPage(int page) {
		final Map<String, String> parameters = new LinkedHashMap<String, String>(mParameters);
		if(page != 1)
			parameters.put(PAGE, Integer.toString(page));
		else
			parameters.remove(PAGE);
		return new SearchFilter(parameters, mSearchText);
	}

	/** @param date See {@link MessageSearch.Result#getArrivedUntil()}: The other pages do not move because of new messages. */
	SearchFilter withArrivedUntil(Date date) {
		final Map<String, String> parameters = new LinkedHashMap<String, String>(mParameters);
		parameters.put(UNTIL, Long.toString(date.getTime()));
		return new SearchFilter(parameters, mSearchText);
	}

	/** Adds the parameters to a form as hidden inputs, without the given ones, for which the form has controls or which it resets. */
	void addHiddenInputs(HTMLNode form, String... except) {
		final Map<String, String> parameters = new LinkedHashMap<String, String>(mParameters);
		for(String name : except)
			parameters.remove(name);
		for(Map.Entry<String, String> parameter : parameters.entrySet()) {
			form.addChild("input", new String[] { "type", "name", "value" }, new String[] { "hidden", parameter.getKey(), parameter.getValue() });
		}
	}

	String getURI() {
		final StringBuilder uri = new StringBuilder();
		for(Map.Entry<String, String> parameter : mParameters.entrySet()) {
			try {
				uri.append(uri.length() == 0 ? '?' : '&').append(parameter.getKey()).append('=')
					.append(URLEncoder.encode(parameter.getValue(), "UTF-8"));
			} catch(UnsupportedEncodingException e) {
				throw new Error(e);
			}
		}
		return SearchPage.getURI() + uri;
	}

}
